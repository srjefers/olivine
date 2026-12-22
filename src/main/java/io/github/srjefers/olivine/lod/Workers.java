package io.github.srjefers.olivine.lod;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * The background threads that build columns and meshes.
 *
 * <p>There are two kinds of work. Build jobs, one per captured chunk, go
 * first. Mesh requests, one per section, are served when no build job waits
 * and are merged: a section asked for several times before a worker gets to
 * it is meshed once. A mesh request can also be made for later: it waits
 * for its time, and what is asked of the same section meanwhile joins it.
 * That is for the coarser sections, which many chunks change one after the
 * other.
 *
 * <p>The render thread only adds work. Adding takes no lock a worker can
 * hold: the queues are lock-free and the semaphore is released, never
 * acquired, by the render thread. A mesh the render thread asks for goes
 * through a queue of its own, which a worker empties into the mesh requests:
 * the set that merges them takes a lock while it changes.
 *
 * <p>Chores are small jobs that must not run on the render thread, such as
 * letting go of GPU memory under a lock that workers take. They go before
 * everything else, and forgetting the waiting work does not forget them.
 *
 * <p>Loads put land read from the files into the store. They come after the
 * builds and before the meshes. The I/O thread adds them and waits while
 * many are waiting, so their queue stays short.
 *
 * @param <B> a build job
 */
public final class Workers<B> {
	private final ConcurrentLinkedQueue<B> builds = new ConcurrentLinkedQueue<>();
	private final AtomicInteger buildCount = new AtomicInteger();
	/**
	 * The requests for meshes of one world. A change of world puts new ones in place, which takes no lock and
	 * does not wait; the old ones are left to the collector.
	 */
	private static final class Requests {
		final ConcurrentLinkedQueue<Long> meshes = new ConcurrentLinkedQueue<>();
		final ConcurrentHashMap.KeySetView<Long, Boolean> meshQueued = ConcurrentHashMap.newKeySet();
		/** Mesh requests made for later: the section, and the time on System.nanoTime from which a worker takes it. */
		final ConcurrentHashMap<Long, Long> later = new ConcurrentHashMap<>();
		/** Meshes the render thread asked for, which a worker passes on to requestMesh. */
		final ConcurrentLinkedQueue<Long> asked = new ConcurrentLinkedQueue<>();
	}

	private volatile Requests requests = new Requests();
	/** No request made for later is due before this time; Long.MAX_VALUE when there is none. */
	private final AtomicLong nextDue = new AtomicLong(Long.MAX_VALUE);
	private final ConcurrentLinkedQueue<Runnable> chores = new ConcurrentLinkedQueue<>();
	private final ConcurrentLinkedQueue<Runnable> loads = new ConcurrentLinkedQueue<>();
	private final AtomicInteger loadCount = new AtomicInteger();
	private final Semaphore work = new Semaphore(0);
	private final Thread[] threads;
	private volatile boolean running = true;

	/**
	 * @param onStart runs first on each worker thread, with its index
	 * @param build builds one chunk
	 * @param mesh meshes one section, given its key
	 */
	public Workers(int count, Consumer<Integer> onStart, Consumer<B> build, LongConsumer mesh, Consumer<Throwable> onError) {
		this.threads = new Thread[count];
		for (int i = 0; i < count; i++) {
			int index = i;
			Thread thread = new Thread(() -> {
				onStart.accept(index);
				while (this.running) {
					try {
						// Sleep until there is work, or until a request made for later is due.
						long due = this.nextDue.get();
						boolean woken = true;
						if (due == Long.MAX_VALUE) {
							this.work.acquire();
						} else {
							woken = this.work.tryAcquire(Math.max(0L, due - System.nanoTime()), TimeUnit.NANOSECONDS);
						}
						this.takeDue();
						if (!woken) {
							continue;
						}
						Requests r = this.requests;
						for (Long key = r.asked.poll(); key != null; key = r.asked.poll()) {
							this.requestMesh(key);
						}
						Runnable chore = this.chores.poll();
						if (chore != null) {
							chore.run();
							continue;
						}
						B job = this.builds.poll();
						if (job != null) {
							this.buildCount.decrementAndGet();
							build.accept(job);
							continue;
						}
						Runnable load = this.loads.poll();
						if (load != null) {
							this.loadCount.decrementAndGet();
							load.run();
							continue;
						}
						Long key = r.meshes.poll();
						if (key != null) {
							// Taken out before meshing, so a change that arrives meanwhile asks again.
							r.meshQueued.remove(key);
							mesh.accept(key);
						}
					} catch (InterruptedException e) {
						return;
					} catch (Throwable t) {
						onError.accept(t);
					}
				}
			}, "Olivine worker " + (i + 1));
			thread.setDaemon(true);
			thread.setPriority(Thread.NORM_PRIORITY - 2);
			this.threads[i] = thread;
		}
	}

	public void start() {
		for (Thread thread : this.threads) {
			thread.start();
		}
	}

	public void addBuild(B job) {
		this.buildCount.incrementAndGet();
		this.builds.add(job);
		this.work.release();
	}

	/** Build jobs that wait for a worker. */
	public int waitingBuilds() {
		return this.buildCount.get();
	}

	public int waitingMeshes() {
		Requests r = this.requests;
		return r.meshQueued.size() + r.later.size();
	}

	/** Puts land read from the files into the store, after the builds. The I/O thread. */
	public void addLoad(Runnable load) {
		this.loadCount.incrementAndGet();
		this.loads.add(load);
		this.work.release();
	}

	/** Loads that wait for a worker. */
	public int waitingLoads() {
		return this.loadCount.get();
	}

	/** Runs a chore on a worker, before any other work. Any thread; takes no lock. */
	public void addChore(Runnable chore) {
		this.chores.add(chore);
		this.work.release();
	}

	/** Asks for a section's mesh from the render thread: takes no lock. */
	public void requestMeshFromRenderThread(long sectionKey) {
		this.requests.asked.add(sectionKey);
		this.work.release();
	}

	/** Workers, and threads other than the render thread: the set that merges requests can take a lock. */
	public void requestMesh(long sectionKey) {
		Requests r = this.requests;
		if (r.meshQueued.add(sectionKey)) {
			r.meshes.add(sectionKey);
			this.work.release();
		}
	}

	/**
	 * Asks for a section's mesh once {@code delayNs} have gone by. Asked again
	 * before then, it is still meshed once, at the time first given.
	 */
	public void requestMeshLater(long sectionKey, long delayNs) {
		long due = System.nanoTime() + delayNs;
		if (this.requests.later.putIfAbsent(sectionKey, due) == null) {
			this.nextDue.accumulateAndGet(due, Math::min);
			// Wakes a worker, which then sleeps no longer than until this is due.
			this.work.release();
		}
	}

	/** Moves the requests whose time has come to the queue. Any worker, between two jobs. */
	private void takeDue() {
		long now = System.nanoTime();
		if (now < this.nextDue.get()) {
			return;
		}
		// Reset first: a request added while this runs lowers the time again, here or in requestMeshLater.
		this.nextDue.set(Long.MAX_VALUE);
		ConcurrentHashMap<Long, Long> later = this.requests.later;
		for (var entry : later.entrySet()) {
			long due = entry.getValue();
			if (due > now) {
				this.nextDue.accumulateAndGet(due, Math::min);
			} else if (later.remove(entry.getKey(), entry.getValue())) {
				this.requestMesh(entry.getKey());
			}
		}
	}

	/**
	 * Forgets the waiting meshes. Work a thread has already begun still
	 * finishes. The builds are kept: a chunk captured before a change of world
	 * still goes to that world's files, and the build itself knows that it
	 * does not go into the store. So are the loads, few by their bound, which
	 * find their world gone and only give back what they counted.
	 */
	public void clear() {
		this.requests = new Requests();
	}
}
