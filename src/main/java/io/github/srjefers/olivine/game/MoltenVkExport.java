package io.github.srjefers.olivine.game;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import java.nio.ByteBuffer;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkExportMetalCommandQueueInfoEXT;
import org.lwjgl.vulkan.VkExportMetalDeviceInfoEXT;
import org.lwjgl.vulkan.VkExportMetalObjectsInfoEXT;
import org.lwjgl.vulkan.VkExportMetalTextureInfoEXT;
import org.lwjgl.vulkan.VkQueue;

/**
 * Gets the Metal objects behind the game's Vulkan objects from MoltenVK.
 *
 * <p>The call is {@code vkExportMetalObjectsEXT} of VK_EXT_metal_objects. The
 * game does not enable that extension, so the function is looked up in four
 * ways and the first that hands back a device and a queue is used. What each
 * lookup returned is kept in {@link #report} for the log.
 */
public final class MoltenVkExport {
	private static final String EXPORT = "vkExportMetalObjectsEXT";
	private static final String GET_CONFIGURATION = "vkGetMoltenVKConfigurationMVK";
	/** MoltenVK's configuration starts with three 32-bit fields: debugMode, shaderConversionFlipVertexY, synchronousQueueSubmits. */
	private static final int SYNCHRONOUS_SUBMITS_OFFSET = 8;

	private final VkDevice vkDevice;
	private final long exportFunction;

	/** The Metal device and command queue the game renders with; never 0. */
	public final long mtlDevice;
	public final long mtlQueue;
	/** The lookup that worked. */
	public final String path;
	/** What every lookup returned. */
	public final String report;

	private MoltenVkExport(VkDevice vkDevice, long exportFunction, long mtlDevice, long mtlQueue, String path, String report) {
		this.vkDevice = vkDevice;
		this.exportFunction = exportFunction;
		this.mtlDevice = mtlDevice;
		this.mtlQueue = mtlQueue;
		this.path = path;
		this.report = report;
	}

	/** The outcome of {@link #open}: an export, or only the report of why there is none. */
	public record Result(MoltenVkExport export, String report) { }

	public static Result open(VulkanDevice device) {
		VkDevice vk = device.vkDevice();
		VkQueue queue = device.graphicsQueue().vkQueue();
		boolean enabled = vk.getCapabilities().VK_EXT_metal_objects;
		String[] names = {"device capabilities", "vkGetDeviceProcAddr", "vkGetInstanceProcAddr", "library symbol"};
		long[] addresses = {
			vk.getCapabilities().vkExportMetalObjectsEXT,
			VK10.vkGetDeviceProcAddr(vk, EXPORT),
			VK10.vkGetInstanceProcAddr(vk.getPhysicalDevice().getInstance(), EXPORT),
			VK.getFunctionProvider().getFunctionAddress(EXPORT),
		};
		StringBuilder report = new StringBuilder("VK_EXT_metal_objects enabled=" + enabled);
		MoltenVkExport found = null;
		for (int i = 0; i < names.length; i++) {
			report.append("; ").append(names[i]).append('=');
			if (addresses[i] == 0L) {
				report.append("not found");
				continue;
			}
			long[] objects = exportDeviceAndQueue(vk, queue, addresses[i]);
			boolean works = objects[0] != 0L && objects[1] != 0L;
			report.append(works ? "works" : "found, but device " + (objects[0] != 0L ? "returned" : "missing")
				+ " and queue " + (objects[1] != 0L ? "returned" : "missing"));
			if (works && found == null) {
				found = new MoltenVkExport(vk, addresses[i], objects[0], objects[1], names[i], "");
			}
		}
		if (found == null) {
			return new Result(null, report.toString());
		}
		report.append("; used=").append(found.path);
		return new Result(new MoltenVkExport(vk, found.exportFunction, found.mtlDevice, found.mtlQueue, found.path, report.toString()),
			report.toString());
	}

	/**
	 * Reads how MoltenVK submits the game's commands.
	 *
	 * <p>A Metal pass committed before the game's submit runs ahead of the
	 * game's frame only if MoltenVK commits the game's commands on the thread
	 * that submits them. That is its default. With
	 * MVK_CONFIG_SYNCHRONOUS_QUEUE_SUBMITS off it hands every submit to a
	 * queue of its own, and the order is no longer ours to set.
	 *
	 * <p>{@code vkGetMoltenVKConfigurationMVK} copies as many bytes of the
	 * configuration as it is asked for, and answers VK_INCOMPLETE when that is
	 * not all of it; the first twelve are asked for. It gives the global
	 * configuration, which is the build's settings and the environment
	 * variables. An instance takes a copy of it when it is made, and the queue
	 * reads the setting once, when it is made. Settings the game handed over
	 * with its instance would not show here; 26.4 hands over none.
	 *
	 * @return 1 when submits are synchronous, 0 when they are not, -1 when the setting could not be read
	 */
	public static int synchronousSubmits() {
		// The library's own symbol: a function outside the Vulkan API is not found through the instance or the device.
		long function = VK.getFunctionProvider().getFunctionAddress(GET_CONFIGURATION);
		if (function == 0L) {
			return -1;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			int wanted = SYNCHRONOUS_SUBMITS_OFFSET + Integer.BYTES;
			ByteBuffer configuration = stack.calloc(wanted);
			PointerBuffer size = stack.mallocPointer(1).put(0, wanted);
			int result = JNI.callPPPI(0L, MemoryUtil.memAddress(configuration), MemoryUtil.memAddress(size), function);
			if (result < 0 || size.get(0) < wanted) {
				return -1;
			}
			return configuration.getInt(SYNCHRONOUS_SUBMITS_OFFSET) != 0 ? 1 : 0;
		}
	}

	/** The Metal texture behind a Vulkan image, or 0. The pointer is valid as long as the image is. */
	public long texture(long vkImage) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkExportMetalTextureInfoEXT texture = VkExportMetalTextureInfoEXT.calloc(stack)
				.sType$Default()
				.image(vkImage)
				.plane(VK11.VK_IMAGE_ASPECT_PLANE_0_BIT);
			VkExportMetalObjectsInfoEXT info = VkExportMetalObjectsInfoEXT.calloc(stack).sType$Default().pNext(texture);
			JNI.callPPV(this.vkDevice.address(), info.address(), this.exportFunction);
			return texture.mtlTexture();
		}
	}

	private static long[] exportDeviceAndQueue(VkDevice vk, VkQueue queue, long function) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkExportMetalDeviceInfoEXT device = VkExportMetalDeviceInfoEXT.calloc(stack).sType$Default();
			VkExportMetalCommandQueueInfoEXT commandQueue = VkExportMetalCommandQueueInfoEXT.calloc(stack).sType$Default().queue(queue);
			// Each typed pNext call puts its structure at the head of the chain and keeps the rest behind it.
			VkExportMetalObjectsInfoEXT info = VkExportMetalObjectsInfoEXT.calloc(stack).sType$Default().pNext(device).pNext(commandQueue);
			JNI.callPPV(vk.address(), info.address(), function);
			return new long[] {device.mtlDevice(), commandQueue.mtlCommandQueue()};
		}
	}

	/**
	 * Tries MoltenVK's older, deprecated getters and says whether they give the
	 * same objects. Phase 0 records this; nothing uses the result.
	 */
	public String checkDeprecatedGetters(VulkanDevice device, long vkImage, long expectedTexture) {
		StringBuilder sb = new StringBuilder();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			long out = stack.nmalloc(8, 8);
			sb.append("vkGetMTLDeviceMVK=").append(
				callGetter("vkGetMTLDeviceMVK", this.vkDevice.getPhysicalDevice().address(), out, this.mtlDevice));
			sb.append("; vkGetMTLCommandQueueMVK=").append(
				callGetter("vkGetMTLCommandQueueMVK", device.graphicsQueue().vkQueue().address(), out, this.mtlQueue));
			sb.append("; vkGetMTLTextureMVK=").append(callGetter("vkGetMTLTextureMVK", vkImage, out, expectedTexture));
		}
		return sb.toString();
	}

	private static String callGetter(String name, long handle, long out, long expected) {
		long function = VK.getFunctionProvider().getFunctionAddress(name);
		if (function == 0L) {
			return "not exported";
		}
		org.lwjgl.system.MemoryUtil.memPutAddress(out, 0L);
		JNI.callPPV(handle, out, function);
		long got = org.lwjgl.system.MemoryUtil.memGetAddress(out);
		return got == 0L ? "returns nothing" : got == expected ? "same object" : "a different object";
	}
}
