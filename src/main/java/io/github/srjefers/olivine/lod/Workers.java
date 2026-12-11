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
 * acquired, by the render thread.
 *
 * @param <B> a build job
 */
public final class Workers<B> {
	private final ConcurrentLinkedQueue<B> builds = new ConcurrentLinkedQueue<>();
	private final AtomicInteger buildCount = new AtomicInteger();
	private final ConcurrentLinkedQueue<Long> meshes = new ConcurrentLinkedQueue<>();
	private final ConcurrentHashMap.KeySetView<Long, Boolean> meshQueued = ConcurrentHashMap.newKeySet();
	/** Mesh requests made for later: the section, and the time on System.nanoTime from which a worker takes it. */
	private final ConcurrentHashMap<Long, Long> later = new ConcurrentHashMap<>();
	/** No request made for later is due before this time; Long.MAX_VALUE when there is none. */
	private final AtomicLong nextDue = new AtomicLong(Long.MAX_VALUE);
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
						B job = this.builds.poll();
						if (job != null) {
							this.buildCount.decrementAndGet();
							build.accept(job);
							continue;
						}
						Long key = this.meshes.poll();
						if (key != null) {
							// Taken out before meshing, so a change that arrives meanwhile asks again.
							this.meshQueued.remove(key);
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
		return this.meshQueued.size() + this.later.size();
	}

	public void requestMesh(long sectionKey) {
		if (this.meshQueued.add(sectionKey)) {
			this.meshes.add(sectionKey);
			this.work.release();
		}
	}

	/**
	 * Asks for a section's mesh once {@code delayNs} have gone by. Asked again
	 * before then, it is still meshed once, at the time first given.
	 */
	public void requestMeshLater(long sectionKey, long delayNs) {
		long due = System.nanoTime() + delayNs;
		if (this.later.putIfAbsent(sectionKey, due) == null) {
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
		for (var entry : this.later.entrySet()) {
			long due = entry.getValue();
			if (due > now) {
				this.nextDue.accumulateAndGet(due, Math::min);
			} else if (this.later.remove(entry.getKey(), entry.getValue())) {
				this.requestMesh(entry.getKey());
			}
		}
	}

	/** Forgets all waiting work. Work a thread has already begun still finishes. */
	public void clear() {
		while (this.builds.poll() != null) {
			this.buildCount.decrementAndGet();
		}
		while (this.meshes.poll() != null) {
			// Each one is taken out of the set below.
		}
		this.meshQueued.clear();
		this.later.clear();
	}
}
