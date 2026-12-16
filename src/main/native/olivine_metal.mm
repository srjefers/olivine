// Olivine's native bridge to Metal.
//
// The Java side hands over the game's own Metal device, command queue and
// textures (taken from MoltenVK) and asks for whole passes. There is no call
// per draw: one JNI call encodes and commits one pass.
//
// Nothing here waits on the GPU. GPU times arrive later in a completion
// handler and are read by the benchmark after the run.

#import <Foundation/Foundation.h>
#import <Metal/Metal.h>
#import <QuartzCore/CAMetalLayer.h>
#import <objc/runtime.h>

#include <jni.h>
#include <pthread.h>
#include <sys/qos.h>

#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <memory>
#include <string>
#include <time.h>

namespace {

// Clip space comes ready from Java, already flipped in Y to match the
// orientation MoltenVK gives the game's own passes.
NSString* const kShaderSource = @R"(
#include <metal_stdlib>
using namespace metal;

struct VertexIn {
    float3 position [[attribute(0)]];
    float4 color [[attribute(1)]];
};

struct VertexOut {
    float4 position [[position]];
    float4 color;
};

struct Uniforms {
    float4x4 clipFromModel;
};

vertex VertexOut olivine_vertex(VertexIn in [[stage_in]], constant Uniforms& uniforms [[buffer(1)]]) {
    VertexOut out;
    out.position = uniforms.clipFromModel * float4(in.position, 1.0);
    out.color = in.color;
    return out;
}

fragment float4 olivine_fragment(VertexOut in [[stage_in]]) {
    return in.color;
}
)";

// Bytes per vertex: three floats and four colour bytes, the same layout as
// the game's POSITION_COLOR format, so one mesh serves both renderers.
const NSUInteger kVertexStride = 16;

struct Context {
    id<MTLDevice> device;
    id<MTLCommandQueue> queue;
    id<MTLRenderPipelineState> pipeline;
    id<MTLDepthStencilState> depthState;
    MTLPixelFormat colorFormat = MTLPixelFormatInvalid;
    MTLPixelFormat depthFormat = MTLPixelFormatInvalid;
    id<MTLBuffer> vertices;
    id<MTLBuffer> indices;
    uint32_t quadCount = 0;
    // GPU time of the pass drawn for each recorded frame, in nanoseconds; -1 until known.
    std::unique_ptr<std::atomic<int64_t>[]> gpuNs;
    int32_t gpuCapacity = 0;
    std::atomic<int64_t> passesCommitted{0};
    std::atomic<int64_t> passesCompleted{0};
    std::atomic<int64_t> passesFailed{0};
    std::string error;
};

Context* contextOf(jlong handle) {
    return reinterpret_cast<Context*>(static_cast<intptr_t>(handle));
}

id objectOf(jlong pointer) {
    return (__bridge id)reinterpret_cast<void*>(static_cast<intptr_t>(pointer));
}

void setError(Context* context, NSString* what, NSError* error) {
    NSString* text = error ? [NSString stringWithFormat:@"%@: %@", what, error.localizedDescription] : what;
    context->error = text.UTF8String;
}

const char* formatName(MTLPixelFormat format) {
    switch (format) {
        case MTLPixelFormatRGBA8Unorm: return "RGBA8Unorm";
        case MTLPixelFormatRGBA8Unorm_sRGB: return "RGBA8Unorm_sRGB";
        case MTLPixelFormatBGRA8Unorm: return "BGRA8Unorm";
        case MTLPixelFormatBGRA8Unorm_sRGB: return "BGRA8Unorm_sRGB";
        case MTLPixelFormatDepth32Float: return "Depth32Float";
        case MTLPixelFormatDepth32Float_Stencil8: return "Depth32Float_Stencil8";
        case MTLPixelFormatDepth16Unorm: return "Depth16Unorm";
        default: return "other";
    }
}

// ---- Benchmark only: GPU time of every command buffer on the game's queue ----
//
// The game's own command buffers are made inside MoltenVK and nothing hands
// them out. To time them, the queue's three factory methods are replaced with
// versions that add a completion handler to each new buffer. The handler reads
// the buffer's GPU start and end times, which Metal fills in by itself; nothing
// waits. This is a measuring tool for the development benchmark, switched on
// by the benchmark, and not something the renderer relies on.

// Command buffers of one frame whose start and end on the GPU are kept. The
// game's frame has fewer; a frame with more has no busy time.
const int32_t kSpansPerFrame = 8;

struct QueueTimer {
    // Sum of the GPU time of the command buffers created during each recorded frame.
    std::unique_ptr<std::atomic<int64_t>[]> ns;
    std::unique_ptr<std::atomic<int32_t>[]> buffers;
    // When the GPU started and finished each of those command buffers, in
    // nanoseconds of host time: two numbers per buffer, kSpansPerFrame buffers
    // per frame. Their spans can overlap, so the sum above can count the same
    // moment twice; the busy time worked out from these does not. The memory
    // comes zeroed from calloc and takes no room until a frame writes to it.
    std::atomic<int64_t>* spans = nullptr;
    int32_t capacity = 0;
    // The frame being recorded, or -1.
    std::atomic<int32_t> frame{-1};
    std::atomic<int64_t> seen{0};
    void* queue = nullptr;
};

QueueTimer* gTimer = nullptr;
char gTimedKey;

void timeCommandBuffer(id queue, id<MTLCommandBuffer> buffer) {
    QueueTimer* timer = gTimer;
    if (timer == nullptr || buffer == nil || (__bridge void*)queue != timer->queue) {
        return;
    }
    // One factory method may be built on another; time each buffer once.
    if (objc_getAssociatedObject(buffer, &gTimedKey) != nil) {
        return;
    }
    objc_setAssociatedObject(buffer, &gTimedKey, @YES, OBJC_ASSOCIATION_RETAIN_NONATOMIC);
    timer->seen.fetch_add(1, std::memory_order_relaxed);
    const int32_t frame = timer->frame.load(std::memory_order_relaxed);
    if (frame < 0 || frame >= timer->capacity) {
        return;
    }
    [buffer addCompletedHandler:^(id<MTLCommandBuffer> finished) {
        const int64_t start = static_cast<int64_t>(finished.GPUStartTime * 1e9);
        const int64_t end = static_cast<int64_t>(finished.GPUEndTime * 1e9);
        if (end > start) {
            timer->ns[frame].fetch_add(end - start, std::memory_order_relaxed);
        }
        const int32_t slot = timer->buffers[frame].fetch_add(1, std::memory_order_relaxed);
        if (slot < kSpansPerFrame && end > start) {
            std::atomic<int64_t>* span = timer->spans + (static_cast<size_t>(frame) * kSpansPerFrame + slot) * 2;
            span[0].store(start, std::memory_order_relaxed);
            span[1].store(end, std::memory_order_relaxed);
        }
    }];
}

// The time during which at least one of a frame's command buffers was running
// on the GPU, or -1 when the frame had more buffers than are kept.
int64_t busyTime(const QueueTimer* timer, int32_t frame, int32_t finishedBuffers) {
    if (finishedBuffers > kSpansPerFrame) {
        return -1;
    }
    int64_t starts[kSpansPerFrame];
    int64_t ends[kSpansPerFrame];
    int32_t count = 0;
    const std::atomic<int64_t>* spans = timer->spans + static_cast<size_t>(frame) * kSpansPerFrame * 2;
    for (int32_t slot = 0; slot < finishedBuffers; slot++) {
        const int64_t start = spans[slot * 2].load(std::memory_order_relaxed);
        const int64_t end = spans[slot * 2 + 1].load(std::memory_order_relaxed);
        if (end <= start) {
            continue;
        }
        // Keep the spans in the order they started.
        int32_t at = count++;
        while (at > 0 && starts[at - 1] > start) {
            starts[at] = starts[at - 1];
            ends[at] = ends[at - 1];
            at--;
        }
        starts[at] = start;
        ends[at] = end;
    }
    int64_t busy = 0;
    int64_t reached = INT64_MIN;
    for (int32_t i = 0; i < count; i++) {
        if (ends[i] > reached) {
            busy += ends[i] - (starts[i] > reached ? starts[i] : reached);
            reached = ends[i];
        }
    }
    return busy;
}

bool wrapFactory(Class queueClass, SEL selector, bool takesDescriptor) {
    Method method = class_getInstanceMethod(queueClass, selector);
    if (method == nullptr) {
        return false;
    }
    IMP original = method_getImplementation(method);
    IMP replacement;
    if (takesDescriptor) {
        typedef id (*Factory)(id, SEL, id);
        replacement = imp_implementationWithBlock(^id(id self, id descriptor) {
            id buffer = reinterpret_cast<Factory>(original)(self, selector, descriptor);
            timeCommandBuffer(self, buffer);
            return buffer;
        });
    } else {
        typedef id (*Factory)(id, SEL);
        replacement = imp_implementationWithBlock(^id(id self) {
            id buffer = reinterpret_cast<Factory>(original)(self, selector);
            timeCommandBuffer(self, buffer);
            return buffer;
        });
    }
    // Override in the queue's own class, so a method inherited from a shared
    // superclass is left as it is for every other class.
    if (!class_addMethod(queueClass, selector, replacement, method_getTypeEncoding(method))) {
        method_setImplementation(method, replacement);
    }
    return true;
}

// Benchmark only: the time spent asking a window layer for its next drawable.
// The call blocks while the display has no drawable free, and MoltenVK makes
// it inside the game's submit, so this is the part of the submit that waits.
std::atomic<int64_t> gDrawableWaitNs{0};

bool wrapNextDrawable() {
    Class layerClass = [CAMetalLayer class];
    SEL selector = @selector(nextDrawable);
    Method method = class_getInstanceMethod(layerClass, selector);
    if (method == nullptr) {
        return false;
    }
    typedef id (*NextDrawable)(id, SEL);
    NextDrawable original = reinterpret_cast<NextDrawable>(method_getImplementation(method));
    IMP replacement = imp_implementationWithBlock(^id(id self) {
        const uint64_t start = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);
        id drawable = original(self, selector);
        gDrawableWaitNs.fetch_add(static_cast<int64_t>(clock_gettime_nsec_np(CLOCK_UPTIME_RAW) - start),
                                  std::memory_order_relaxed);
        return drawable;
    });
    method_setImplementation(method, replacement);
    return true;
}

}  // namespace

extern "C" {

// Sets the quality-of-service class of the calling thread: 0 background,
// 1 utility, anything else user-initiated. Returns 0 when it worked.
JNIEXPORT jint JNICALL Java_io_github_srjefers_olivine_metal_NativeThread_setQos(JNIEnv*, jclass, jint qos) {
    const qos_class_t qosClass = qos == 0 ? QOS_CLASS_BACKGROUND : qos == 1 ? QOS_CLASS_UTILITY : QOS_CLASS_USER_INITIATED;
    return static_cast<jint>(pthread_set_qos_class_self_np(qosClass, 0));
}

JNIEXPORT jint JNICALL Java_io_github_srjefers_olivine_metal_NativeThread_currentQos(JNIEnv*, jclass) {
    return static_cast<jint>(qos_class_self());
}

JNIEXPORT jboolean JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_startDrawableTimer(JNIEnv*, jclass) {
    static bool wrapped = false;
    if (!wrapped) {
        wrapped = wrapNextDrawable();
    }
    return wrapped ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_takeDrawableWaitNs(JNIEnv*, jclass) {
    return static_cast<jlong>(gDrawableWaitNs.exchange(0, std::memory_order_relaxed));
}

// Benchmark only. Starts timing every command buffer made on this queue.
// Returns how many of the queue's three factory methods were wrapped, or -1.
JNIEXPORT jint JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_startQueueTimer(
    JNIEnv*, jclass, jlong queuePointer, jint capacity) {
    @autoreleasepool {
        id queue = objectOf(queuePointer);
        if (queue == nil || capacity <= 0 || gTimer != nullptr) {
            return -1;
        }
        QueueTimer* timer = new QueueTimer();
        timer->capacity = capacity;
        timer->ns.reset(new std::atomic<int64_t>[capacity]);
        timer->buffers.reset(new std::atomic<int32_t>[capacity]);
        for (int32_t i = 0; i < capacity; i++) {
            timer->ns[i].store(0, std::memory_order_relaxed);
            timer->buffers[i].store(0, std::memory_order_relaxed);
        }
        timer->spans = static_cast<std::atomic<int64_t>*>(
            calloc(static_cast<size_t>(capacity) * kSpansPerFrame * 2, sizeof(std::atomic<int64_t>)));
        if (timer->spans == nullptr) {
            delete timer;
            return -1;
        }
        timer->queue = (__bridge void*)queue;
        gTimer = timer;
        Class queueClass = object_getClass(queue);
        int wrapped = 0;
        wrapped += wrapFactory(queueClass, @selector(commandBuffer), false) ? 1 : 0;
        wrapped += wrapFactory(queueClass, @selector(commandBufferWithUnretainedReferences), false) ? 1 : 0;
        wrapped += wrapFactory(queueClass, @selector(commandBufferWithDescriptor:), true) ? 1 : 0;
        return wrapped;
    }
}

// Benchmark only. Command buffers made from now on count towards this frame; -1 stops counting.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_setTimerFrame(JNIEnv*, jclass, jint frameIndex) {
    QueueTimer* timer = gTimer;
    if (timer != nullptr) {
        timer->frame.store(frameIndex, std::memory_order_relaxed);
    }
}

// Benchmark only. For each recorded frame, fills `nanoseconds` with the summed
// GPU time of its command buffers, `busy` with the time during which at least
// one of them was running on the GPU, and `buffers` with how many of them have
// finished. Returns how many command buffers the timer has seen in all.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_queueTimes(
    JNIEnv* env, jclass, jlongArray nanoseconds, jlongArray busy, jintArray buffers) {
    QueueTimer* timer = gTimer;
    if (timer == nullptr) {
        return -1;
    }
    const jsize length = env->GetArrayLength(nanoseconds);
    const jsize busyLength = env->GetArrayLength(busy);
    const jsize bufferLength = env->GetArrayLength(buffers);
    for (jsize i = 0; i < length && i < timer->capacity; i++) {
        const jlong value = timer->ns[i].load(std::memory_order_relaxed);
        env->SetLongArrayRegion(nanoseconds, i, 1, &value);
        const jint count = timer->buffers[i].load(std::memory_order_relaxed);
        if (i < busyLength) {
            const jlong busyValue = busyTime(timer, i, count);
            env->SetLongArrayRegion(busy, i, 1, &busyValue);
        }
        if (i < bufferLength) {
            env->SetIntArrayRegion(buffers, i, 1, &count);
        }
    }
    return static_cast<jlong>(timer->seen.load(std::memory_order_relaxed));
}

// The Metal pixel format of a texture, as its raw number; 0 for a null pointer.
JNIEXPORT jint JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_pixelFormat(JNIEnv*, jclass, jlong texturePointer) {
    @autoreleasepool {
        id<MTLTexture> texture = objectOf(texturePointer);
        return texture == nil ? 0 : static_cast<jint>(texture.pixelFormat);
    }
}

// Creates the context and compiles the shaders and the pipeline for the given
// attachment formats. Slow (it compiles); call it off the render thread.
// Returns 0 when a pointer is null; otherwise a context, which is unusable if
// its error text is set.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_create(
    JNIEnv*, jclass, jlong devicePointer, jlong queuePointer, jint colorFormat, jint depthFormat, jint gpuTimeCapacity) {
    @autoreleasepool {
        id<MTLDevice> device = objectOf(devicePointer);
        id<MTLCommandQueue> queue = objectOf(queuePointer);
        if (device == nil || queue == nil) {
            return 0;
        }

        Context* context = new Context();
        context->device = device;
        context->queue = queue;
        context->colorFormat = static_cast<MTLPixelFormat>(colorFormat);
        context->depthFormat = static_cast<MTLPixelFormat>(depthFormat);
        context->gpuCapacity = gpuTimeCapacity;
        if (gpuTimeCapacity > 0) {
            context->gpuNs.reset(new std::atomic<int64_t>[gpuTimeCapacity]);
            for (int32_t i = 0; i < gpuTimeCapacity; i++) {
                context->gpuNs[i].store(-1, std::memory_order_relaxed);
            }
        }

        NSError* error = nil;
        id<MTLLibrary> library = [device newLibraryWithSource:kShaderSource options:nil error:&error];
        if (library == nil) {
            setError(context, @"shader compile failed", error);
            return static_cast<jlong>(reinterpret_cast<intptr_t>(context));
        }

        MTLVertexDescriptor* vertexDescriptor = [MTLVertexDescriptor vertexDescriptor];
        vertexDescriptor.attributes[0].format = MTLVertexFormatFloat3;
        vertexDescriptor.attributes[0].offset = 0;
        vertexDescriptor.attributes[0].bufferIndex = 0;
        vertexDescriptor.attributes[1].format = MTLVertexFormatUChar4Normalized;
        vertexDescriptor.attributes[1].offset = 12;
        vertexDescriptor.attributes[1].bufferIndex = 0;
        vertexDescriptor.layouts[0].stride = kVertexStride;

        MTLRenderPipelineDescriptor* pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
        pipelineDescriptor.label = @"Olivine test mesh";
        pipelineDescriptor.vertexFunction = [library newFunctionWithName:@"olivine_vertex"];
        pipelineDescriptor.fragmentFunction = [library newFunctionWithName:@"olivine_fragment"];
        pipelineDescriptor.vertexDescriptor = vertexDescriptor;
        pipelineDescriptor.colorAttachments[0].pixelFormat = context->colorFormat;
        pipelineDescriptor.depthAttachmentPixelFormat = context->depthFormat;
        context->pipeline = [device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&error];
        if (context->pipeline == nil) {
            setError(context, @"pipeline creation failed", error);
            return static_cast<jlong>(reinterpret_cast<intptr_t>(context));
        }

        // The game's depth is reversed: near is 1, far is 0.
        MTLDepthStencilDescriptor* depthDescriptor = [[MTLDepthStencilDescriptor alloc] init];
        depthDescriptor.depthCompareFunction = MTLCompareFunctionGreaterEqual;
        depthDescriptor.depthWriteEnabled = YES;
        context->depthState = [device newDepthStencilStateWithDescriptor:depthDescriptor];

        return static_cast<jlong>(reinterpret_cast<intptr_t>(context));
    }
}

// The last error text, or null when there is none.
JNIEXPORT jstring JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_error(JNIEnv* env, jclass, jlong handle) {
    Context* context = contextOf(handle);
    if (context == nullptr || context->error.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(context->error.c_str());
}

// Copies the mesh into two Metal buffers in shared storage. Vertices are
// 16 bytes each; indices are 32-bit, six per quad.
JNIEXPORT jboolean JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_setMesh(
    JNIEnv* env, jclass, jlong handle, jobject vertexBytes, jint vertexByteCount, jobject indexBytes, jint indexCount) {
    @autoreleasepool {
        Context* context = contextOf(handle);
        void* vertexData = env->GetDirectBufferAddress(vertexBytes);
        void* indexData = env->GetDirectBufferAddress(indexBytes);
        if (context == nullptr || vertexData == nullptr || indexData == nullptr || vertexByteCount <= 0 || indexCount <= 0) {
            return JNI_FALSE;
        }
        context->vertices = [context->device newBufferWithBytes:vertexData
                                                         length:static_cast<NSUInteger>(vertexByteCount)
                                                        options:MTLResourceStorageModeShared];
        context->indices = [context->device newBufferWithBytes:indexData
                                                        length:static_cast<NSUInteger>(indexCount) * sizeof(uint32_t)
                                                       options:MTLResourceStorageModeShared];
        context->vertices.label = @"Olivine test mesh vertices";
        context->indices.label = @"Olivine test mesh indices";
        context->quadCount = static_cast<uint32_t>(indexCount) / 6;
        return context->vertices != nil && context->indices != nil ? JNI_TRUE : JNI_FALSE;
    }
}

// Encodes and commits one pass on the game's queue: clear colour and depth,
// draw the mesh split into `draws` draw calls, store both. Returns at once.
//
// frameIndex tags the pass's GPU time for the benchmark; -1 means do not record.
// Returns 0, or a negative number when nothing was drawn.
JNIEXPORT jint JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_drawPass(
    JNIEnv* env, jclass, jlong handle, jlong colorTexturePointer, jlong depthTexturePointer, jfloatArray clipFromModel,
    jfloat clearRed, jfloat clearGreen, jfloat clearBlue, jfloat clearAlpha, jint draws, jint frameIndex) {
    @autoreleasepool {
        Context* context = contextOf(handle);
        if (context == nullptr || context->pipeline == nil || context->vertices == nil) {
            return -1;
        }
        id<MTLTexture> color = objectOf(colorTexturePointer);
        id<MTLTexture> depth = objectOf(depthTexturePointer);
        if (color == nil || depth == nil) {
            return -2;
        }
        if (color.pixelFormat != context->colorFormat || depth.pixelFormat != context->depthFormat) {
            return -3;
        }
        float matrix[16];
        env->GetFloatArrayRegion(clipFromModel, 0, 16, matrix);

        MTLRenderPassDescriptor* pass = [MTLRenderPassDescriptor renderPassDescriptor];
        pass.colorAttachments[0].texture = color;
        pass.colorAttachments[0].loadAction = MTLLoadActionClear;
        pass.colorAttachments[0].storeAction = MTLStoreActionStore;
        pass.colorAttachments[0].clearColor = MTLClearColorMake(clearRed, clearGreen, clearBlue, clearAlpha);
        pass.depthAttachment.texture = depth;
        pass.depthAttachment.loadAction = MTLLoadActionClear;
        pass.depthAttachment.storeAction = MTLStoreActionStore;
        pass.depthAttachment.clearDepth = 0.0;

        id<MTLCommandBuffer> commandBuffer = [context->queue commandBuffer];
        commandBuffer.label = @"Olivine pass";
        id<MTLRenderCommandEncoder> encoder = [commandBuffer renderCommandEncoderWithDescriptor:pass];
        if (encoder == nil) {
            return -4;
        }
        encoder.label = @"Olivine test mesh";
        [encoder setRenderPipelineState:context->pipeline];
        [encoder setDepthStencilState:context->depthState];
        // The Y flip in the matrix turns the mesh's counter-clockwise faces clockwise.
        [encoder setFrontFacingWinding:MTLWindingClockwise];
        [encoder setCullMode:MTLCullModeBack];
        [encoder setVertexBuffer:context->vertices offset:0 atIndex:0];
        [encoder setVertexBytes:matrix length:sizeof(matrix) atIndex:1];

        const uint32_t quads = context->quadCount;
        const uint32_t count = draws < 1 ? 1 : static_cast<uint32_t>(draws);
        for (uint32_t i = 0; i < count; i++) {
            const uint32_t first = static_cast<uint32_t>(static_cast<uint64_t>(i) * quads / count);
            const uint32_t end = static_cast<uint32_t>(static_cast<uint64_t>(i + 1) * quads / count);
            if (end > first) {
                [encoder drawIndexedPrimitives:MTLPrimitiveTypeTriangle
                                    indexCount:(end - first) * 6
                                     indexType:MTLIndexTypeUInt32
                                   indexBuffer:context->indices
                             indexBufferOffset:static_cast<NSUInteger>(first) * 6 * sizeof(uint32_t)];
            }
        }
        [encoder endEncoding];

        [commandBuffer addCompletedHandler:^(id<MTLCommandBuffer> finished) {
            if (finished.status == MTLCommandBufferStatusError) {
                context->passesFailed.fetch_add(1, std::memory_order_relaxed);
            }
            context->passesCompleted.fetch_add(1, std::memory_order_relaxed);
            if (frameIndex >= 0 && frameIndex < context->gpuCapacity) {
                const double seconds = finished.GPUEndTime - finished.GPUStartTime;
                context->gpuNs[frameIndex].store(static_cast<int64_t>(seconds * 1e9), std::memory_order_relaxed);
            }
        }];
        [commandBuffer commit];
        context->passesCommitted.fetch_add(1, std::memory_order_relaxed);
        return 0;
    }
}

// Copies the recorded GPU times, one per frame index, into `out`.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_gpuTimes(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    Context* context = contextOf(handle);
    if (context == nullptr) {
        return;
    }
    const jsize length = env->GetArrayLength(out);
    for (jsize i = 0; i < length; i++) {
        const jlong value = i < context->gpuCapacity ? context->gpuNs[i].load(std::memory_order_relaxed) : -1;
        env->SetLongArrayRegion(out, i, 1, &value);
    }
}

// Passes committed, completed and failed so far, in that order.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_passCounts(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    Context* context = contextOf(handle);
    if (context == nullptr || env->GetArrayLength(out) < 3) {
        return;
    }
    const jlong values[3] = {
        context->passesCommitted.load(std::memory_order_relaxed),
        context->passesCompleted.load(std::memory_order_relaxed),
        context->passesFailed.load(std::memory_order_relaxed),
    };
    env->SetLongArrayRegion(out, 0, 3, values);
}

// Bytes the Metal device has allocated for this process. This counts the
// game's own textures and buffers too: they live on the same device.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_deviceAllocatedBytes(JNIEnv*, jclass, jlong devicePointer) {
    @autoreleasepool {
        id<MTLDevice> device = objectOf(devicePointer);
        return device == nil ? -1 : static_cast<jlong>(device.currentAllocatedSize);
    }
}

// A one-line description of a Metal device, for the log.
JNIEXPORT jstring JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_describeDevice(
    JNIEnv* env, jclass, jlong devicePointer, jlong queuePointer) {
    @autoreleasepool {
        id<MTLDevice> device = objectOf(devicePointer);
        id<MTLCommandQueue> queue = objectOf(queuePointer);
        if (device == nil) {
            return nullptr;
        }
        NSString* text = [NSString stringWithFormat:@"%@ unifiedMemory=%d queue=%@ queueDevice=%@",
                                                    device.name, device.hasUnifiedMemory, queue.label ?: @"(no label)",
                                                    queue.device == device ? @"same" : @"different"];
        return env->NewStringUTF(text.UTF8String);
    }
}

// A one-line description of a Metal texture, for the log.
JNIEXPORT jstring JNICALL Java_io_github_srjefers_olivine_metal_MetalNative_describeTexture(JNIEnv* env, jclass, jlong texturePointer) {
    @autoreleasepool {
        id<MTLTexture> texture = objectOf(texturePointer);
        if (texture == nil) {
            return nullptr;
        }
        NSString* text = [NSString
            stringWithFormat:@"%s %lux%lu samples=%lu mips=%lu usage=0x%lx storage=%lu hazardTracking=%lu heap=%@ label=%@",
                             formatName(texture.pixelFormat), static_cast<unsigned long>(texture.width),
                             static_cast<unsigned long>(texture.height), static_cast<unsigned long>(texture.sampleCount),
                             static_cast<unsigned long>(texture.mipmapLevelCount), static_cast<unsigned long>(texture.usage),
                             static_cast<unsigned long>(texture.storageMode),
                             static_cast<unsigned long>(texture.hazardTrackingMode), texture.heap ? @"yes" : @"no",
                             texture.label ?: @"(no label)"];
        return env->NewStringUTF(text.UTF8String);
    }
}

}  // extern "C"
