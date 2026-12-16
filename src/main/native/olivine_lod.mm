// Olivine's LOD pass.
//
// Quads live in a few large Metal buffers in shared storage. Worker threads
// write them through the buffers' memory; nothing is copied to the GPU. Each
// frame the Java side hands over a list of draws, a few per visible section,
// and one JNI call encodes and commits the whole pass.
//
// Nothing here waits on the GPU.

#import <Foundation/Foundation.h>
#import <Metal/Metal.h>

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <string>

namespace {

// A quad is four 32-bit words; the layout is described in QuadList.java. The
// vertex shader builds each quad's four corners by itself from the vertex
// number: there is no vertex buffer, and one small index buffer, the same for
// every draw, makes two triangles of each four corners.
//
// A quad's place and reach count columns of its section's level across the
// ground and blocks upwards. A column of level n is 2^n blocks wide, so the
// shader stretches a section by that across the ground; the level comes in
// the draw's flags.
//
// Positions are relative to the camera, so floats keep their precision far
// from the world's origin. Clip space comes ready from Java, already flipped
// in Y to match the orientation MoltenVK gives the game's own passes.
NSString* const kShaderSource = @R"(
#include <metal_stdlib>
using namespace metal;

struct Quad {
    uint place;
    uint reach;
    uint color;
    uint state;
};

struct Draw {
    int block;
    int firstQuad;
    int quadCount;
    int flags;
    packed_float3 origin;
    float unused;
};

struct Frame {
    float4x4 clipFromCamera;
    float clipRadiusSquared;
    float depthScale;
    float debug;
    float farRadiusSquared;
};

struct VertexOut {
    float4 position [[position]];
    float4 color [[flat]];
    float2 fromCamera;
};

// The two edges of each face, counted from the quad's corner: up, down,
// east, west, south, north. First edge cross second edge points outwards.
constant float3 kFirstEdge[6] = {
    float3(0, 0, 1), float3(1, 0, 0), float3(0, 1, 0), float3(0, 0, 1), float3(1, 0, 0), float3(0, 1, 0)
};
constant float3 kSecondEdge[6] = {
    float3(1, 0, 0), float3(0, 0, 1), float3(0, 0, 1), float3(0, 1, 0), float3(0, 1, 0), float3(1, 0, 0)
};
// The game's own fixed shading of block faces.
constant float kShade[6] = {1.0, 0.5, 0.6, 0.6, 0.8, 0.8};
// Debug: the colour each level is tinted with when the frame asks for it.
constant float3 kLevelTint[5] = {
    float3(255, 255, 255), float3(40, 220, 60), float3(60, 120, 255), float3(255, 210, 40), float3(255, 60, 60)
};

vertex VertexOut lod_vertex(uint vertexId [[vertex_id]],
                            uint drawId [[instance_id]],
                            const device Quad* quads [[buffer(0)]],
                            const device Draw* draws [[buffer(1)]],
                            constant Frame& frame [[buffer(2)]]) {
    Quad quad = quads[vertexId / 4];
    // Corners go round the quad: the corner itself, along the first edge, along both, along the second.
    uint corner = vertexId % 4;
    float alongFirst = (corner == 1 || corner == 2) ? 1.0 : 0.0;
    float alongSecond = (corner == 2 || corner == 3) ? 1.0 : 0.0;
    uint face = (quad.place >> 26) & 7;
    float3 position = float3(float(quad.place & 127), float((quad.place >> 14) & 4095), float((quad.place >> 7) & 127));
    position += kFirstEdge[face] * (float(quad.reach & 4095) * alongFirst);
    position += kSecondEdge[face] * (float((quad.reach >> 12) & 4095) * alongSecond);
    uint level = (uint(draws[drawId].flags) >> 4) & 15;
    float wide = float(1u << level);
    float3 fromCamera = float3(draws[drawId].origin) + position * float3(wide, 1.0, wide);

    VertexOut out;
    out.position = frame.clipFromCamera * float4(fromCamera, 1.0);
    // Depth is reversed, so a factor just under one moves the LOD a little
    // further away. Where it lies exactly on real terrain, the terrain wins.
    out.position.z *= frame.depthScale;
    float3 rgb = float3(float(quad.color & 255), float((quad.color >> 8) & 255), float((quad.color >> 16) & 255));
    uint debug = uint(frame.debug);
    if ((debug & 1u) != 0 && level > 0) {
        rgb = mix(rgb, kLevelTint[min(level, 4u)], 0.4);
    }
    out.color = float4(rgb * (kShade[face] / 255.0), 1.0);
    // Debug: a face that looks away from the camera is drawn in magenta. Seen from outside, a closed
    // surface never shows one, so magenta marks a hole: the eye went in through a face that is missing.
    if ((debug & 2u) != 0 && dot(cross(kFirstEdge[face], kSecondEdge[face]), fromCamera) > 0.0) {
        out.color = float4(1.0, 0.0, 1.0, 1.0);
    }
    out.fromCamera = fromCamera.xz;
    return out;
}

fragment float4 lod_fragment(VertexOut in [[stage_in]]) {
    return in.color;
}

// For sections that cross one of the two circles the LOD lies between.
// Nothing is drawn closer than the clip radius, where the game draws real
// terrain, and nothing farther than the far radius, where the LOD ends.
fragment float4 lod_fragment_clipped(VertexOut in [[stage_in]], constant Frame& frame [[buffer(2)]]) {
    float distanceSquared = dot(in.fromCamera, in.fromCamera);
    if (distanceSquared < frame.clipRadiusSquared || distanceSquared > frame.farRadiusSquared) {
        discard_fragment();
    }
    return in.color;
}
)";

// What Java writes into the frame buffer: one header, then one record per draw.
struct FrameHeader {
    float clipFromCamera[16];
    float clipRadiusSquared;
    float depthScale;
    // Debug bits: 1 tints each level above 0, 2 draws the faces that look away from the camera, in magenta.
    float debug;
    float farRadiusSquared;
};

struct DrawRecord {
    int32_t block;
    int32_t firstQuad;
    int32_t quadCount;
    int32_t flags;
    float origin[3];
    float unused;
};

// Bit 0 of a draw's flags: the section crosses one of the two circles the LOD
// lies between. Bits 4 to 7 hold the section's level, which only the shader reads.
const int32_t kDrawClipped = 1;

// Blocks of quad memory at most: 8 GB in blocks of 8 MB. The cap the Java side sets is lower.
const int kMaxBlocks = 1024;
// Quads per indexed draw at most: their four corners each must fit in 16-bit indices.
const int kQuadsPerDraw = 16384;
// Draw tables in flight at most; a frame that finds none free gets one of its own.
const int kTableSlots = 8;

struct TableSlot {
    id<MTLBuffer> buffer;
    std::atomic<bool> busy{false};
};

// Debug: how many loads and passes are remembered to tell whether they overlapped.
const int32_t kLoadRing = 16;

struct LodContext {
    id<MTLDevice> device;
    id<MTLCommandQueue> queue;
    id<MTLRenderPipelineState> opaque;
    id<MTLRenderPipelineState> clipped;
    id<MTLDepthStencilState> depthState;
    // Indices 0 1 2, 0 2 3 for each of kQuadsPerDraw quads.
    id<MTLBuffer> indices;
    MTLPixelFormat colorFormat = MTLPixelFormatInvalid;
    MTLPixelFormat depthFormat = MTLPixelFormatInvalid;

    // Written by one worker at a time, read by the render thread. A block is
    // stored before the count that makes it visible is raised. The render
    // thread only reads a block that holds a mesh it draws, and blocks are
    // released only when none does, so a slot is never read while it is written.
    id<MTLBuffer> blocks[kMaxBlocks];
    std::atomic<int32_t> blockCount{0};

    TableSlot tables[kTableSlots];

    // Bytes of every Metal buffer made here that is still held: the blocks,
    // the index buffer and the draw tables, as Metal sizes them.
    std::atomic<int64_t> bytesHeld{0};

    // GPU time of the pass drawn for each recorded frame, in nanoseconds; -1 until known.
    std::unique_ptr<std::atomic<int64_t>[]> gpuNs;
    int32_t gpuCapacity = 0;
    std::atomic<int64_t> committed{0};
    std::atomic<int64_t> completed{0};
    std::atomic<int64_t> failed{0};
    // The highest serial number among the passes the GPU has finished.
    std::atomic<int64_t> completedSerial{0};
    // GPU time of the passes finished since it was last asked for.
    std::atomic<int64_t> statSumNs{0};
    std::atomic<int64_t> statCount{0};
    std::atomic<int64_t> statMaxNs{0};
    std::string error;

    // What Metal said about the first pass that failed. The completion
    // handler that wins failureClaimed writes the text, then sets failureReady.
    std::atomic<bool> failureClaimed{false};
    std::atomic<bool> failureReady{false};
    std::string failure;
    // Debug: the next pass is counted as failed, whatever the GPU did with it.
    std::atomic<bool> failNext{false};

    // Debug, for the benchmark (olivine.debug.gpuLoad): a fixed piece of GPU
    // arithmetic in a command buffer of its own after each pass, which starts
    // only once the pass has finished. Its own GPU time tells how fast the GPU
    // runs; a large one keeps the GPU busy. Nil and unused unless switched on.
    id<MTLComputePipelineState> load;
    id<MTLBuffer> loadOut;
    id<MTLEvent> passDone;
    uint32_t loadIterations = 0;
    std::atomic<int64_t> lastLoadNs{-1};
    std::atomic<int64_t> loadOverlaps{0};
    // When each of the last few loads ended and passes began, by serial number,
    // to count a pass that began on the GPU before the load ahead of it ended.
    std::atomic<int64_t> loadEndSerial[kLoadRing];
    std::atomic<int64_t> loadEndNs[kLoadRing];
    std::atomic<int64_t> passStartSerial[kLoadRing];
    std::atomic<int64_t> passStartNs[kLoadRing];
    std::atomic<int64_t> pairChecked[kLoadRing];
};

LodContext* contextOf(jlong handle) {
    return reinterpret_cast<LodContext*>(static_cast<intptr_t>(handle));
}

id objectOf(jlong pointer) {
    return (__bridge id)reinterpret_cast<void*>(static_cast<intptr_t>(pointer));
}

void setError(LodContext* context, NSString* what, NSError* error) {
    NSString* text = error ? [NSString stringWithFormat:@"%@: %@", what, error.localizedDescription] : what;
    context->error = text.UTF8String;
}

id<MTLRenderPipelineState> makePipeline(LodContext* context, id<MTLLibrary> library, NSString* fragment, NSString* label) {
    MTLRenderPipelineDescriptor* descriptor = [[MTLRenderPipelineDescriptor alloc] init];
    descriptor.label = label;
    descriptor.vertexFunction = [library newFunctionWithName:@"lod_vertex"];
    descriptor.fragmentFunction = [library newFunctionWithName:fragment];
    descriptor.colorAttachments[0].pixelFormat = context->colorFormat;
    descriptor.depthAttachmentPixelFormat = context->depthFormat;
    NSError* error = nil;
    id<MTLRenderPipelineState> pipeline = [context->device newRenderPipelineStateWithDescriptor:descriptor error:&error];
    if (pipeline == nil) {
        setError(context, [NSString stringWithFormat:@"pipeline %@ failed", label], error);
    }
    return pipeline;
}

// Debug: the load's kernel. Each thread runs four chains of multiply-adds, as many as asked.
NSString* const kLoadSource = @R"(
#include <metal_stdlib>
using namespace metal;
kernel void gpu_load(device float* out [[buffer(0)]], constant uint& iterations [[buffer(1)]],
                     uint id [[thread_position_in_grid]]) {
    float a = float(id & 255u) * 0.001f;
    float b = a + 0.5f;
    float c = a + 0.25f;
    float d = a + 0.75f;
    for (uint i = 0; i < iterations; i++) {
        a = fma(a, 0.9999f, 0.0001f);
        b = fma(b, 0.9999f, 0.0001f);
        c = fma(c, 0.9999f, 0.0001f);
        d = fma(d, 0.9999f, 0.0001f);
    }
    out[id] = a + b + c + d;
}
)";

// Debug: the load's grid, in threads.
const NSUInteger kLoadThreads = 65536;

// Debug: counts pair p, the load after pass p - 1 and pass p, once both are known.
void checkLoadPair(LodContext* context, int64_t p) {
    const int32_t loadSlot = static_cast<int32_t>((p - 1) % kLoadRing);
    const int32_t passSlot = static_cast<int32_t>(p % kLoadRing);
    if (context->loadEndSerial[loadSlot].load() != p - 1 || context->passStartSerial[passSlot].load() != p) {
        return;
    }
    int64_t checked = context->pairChecked[passSlot].load();
    if (checked == p || !context->pairChecked[passSlot].compare_exchange_strong(checked, p)) {
        return;
    }
    if (context->passStartNs[passSlot].load() < context->loadEndNs[loadSlot].load()) {
        context->loadOverlaps.fetch_add(1, std::memory_order_relaxed);
    }
}

// Debug: commits the load after the pass with this serial number. It waits on the GPU for the pass, not on the CPU.
void commitLoad(LodContext* context, int64_t serial) {
    id<MTLCommandBuffer> buffer = [context->queue commandBuffer];
    buffer.label = @"Olivine GPU load (debug)";
    [buffer encodeWaitForEvent:context->passDone value:static_cast<uint64_t>(serial)];
    id<MTLComputeCommandEncoder> compute = [buffer computeCommandEncoder];
    [compute setComputePipelineState:context->load];
    [compute setBuffer:context->loadOut offset:0 atIndex:0];
    const uint32_t iterations = context->loadIterations;
    [compute setBytes:&iterations length:sizeof(iterations) atIndex:1];
    [compute dispatchThreads:MTLSizeMake(kLoadThreads, 1, 1) threadsPerThreadgroup:MTLSizeMake(256, 1, 1)];
    [compute endEncoding];
    [buffer addCompletedHandler:^(id<MTLCommandBuffer> finished) {
        const int64_t end = static_cast<int64_t>(finished.GPUEndTime * 1e9);
        context->lastLoadNs.store(static_cast<int64_t>((finished.GPUEndTime - finished.GPUStartTime) * 1e9));
        const int32_t slot = static_cast<int32_t>(serial % kLoadRing);
        context->loadEndNs[slot].store(end);
        context->loadEndSerial[slot].store(serial);
        checkLoadPair(context, serial + 1);
    }];
    [buffer commit];
}

}  // namespace

extern "C" {

// Creates the context and compiles the shaders and the two pipelines for the
// given attachment formats. Slow (it compiles); call it off the render
// thread. Returns 0 when a pointer is null; otherwise a context, which is
// unusable if its error text is set.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_create(
    JNIEnv*, jclass, jlong devicePointer, jlong queuePointer, jint colorFormat, jint depthFormat, jint gpuTimeCapacity) {
    @autoreleasepool {
        id<MTLDevice> device = objectOf(devicePointer);
        id<MTLCommandQueue> queue = objectOf(queuePointer);
        if (device == nil || queue == nil) {
            return 0;
        }
        LodContext* context = new LodContext();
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
        const jlong handle = static_cast<jlong>(reinterpret_cast<intptr_t>(context));

        NSError* error = nil;
        id<MTLLibrary> library = [device newLibraryWithSource:kShaderSource options:nil error:&error];
        if (library == nil) {
            setError(context, @"shader compile failed", error);
            return handle;
        }
        context->opaque = makePipeline(context, library, @"lod_fragment", @"Olivine LOD");
        context->clipped = makePipeline(context, library, @"lod_fragment_clipped", @"Olivine LOD, clipped");
        if (context->opaque == nil || context->clipped == nil) {
            return handle;
        }

        // The game's depth is reversed: near is 1, far is 0.
        MTLDepthStencilDescriptor* depthDescriptor = [[MTLDepthStencilDescriptor alloc] init];
        depthDescriptor.depthCompareFunction = MTLCompareFunctionGreaterEqual;
        depthDescriptor.depthWriteEnabled = YES;
        context->depthState = [device newDepthStencilStateWithDescriptor:depthDescriptor];

        const NSUInteger indexBytes = static_cast<NSUInteger>(kQuadsPerDraw) * 6 * sizeof(uint16_t);
        context->indices = [device newBufferWithLength:indexBytes options:MTLResourceStorageModeShared];
        if (context->indices == nil) {
            setError(context, @"the index buffer was not made", nil);
            return handle;
        }
        context->indices.label = @"Olivine quad indices";
        context->bytesHeld.fetch_add(static_cast<int64_t>(context->indices.allocatedSize));
        uint16_t* index = static_cast<uint16_t*>(context->indices.contents);
        for (int quad = 0; quad < kQuadsPerDraw; quad++) {
            const uint16_t first = static_cast<uint16_t>(quad * 4);
            *index++ = first;
            *index++ = first + 1;
            *index++ = first + 2;
            *index++ = first;
            *index++ = first + 2;
            *index++ = first + 3;
        }
        return handle;
    }
}

// The last error text, or null when there is none.
JNIEXPORT jstring JNICALL Java_io_github_srjefers_olivine_metal_LodNative_error(JNIEnv* env, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    if (context == nullptr || context->error.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(context->error.c_str());
}

// Makes the block of quad memory at an index, in shared storage. Returns its
// size in bytes, or -1. The Java side picks the index and makes one block at a
// time, so both sides always agree on which blocks exist.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_newBlock(
    JNIEnv*, jclass, jlong handle, jint index, jint bytes) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr || bytes <= 0 || index < 0 || index >= kMaxBlocks || context->blocks[index] != nil) {
            return -1;
        }
        id<MTLBuffer> buffer = [context->device newBufferWithLength:static_cast<NSUInteger>(bytes)
                                                            options:MTLResourceStorageModeShared];
        if (buffer == nil) {
            return -1;
        }
        buffer.label = [NSString stringWithFormat:@"Olivine quads %d", index];
        context->blocks[index] = buffer;
        context->bytesHeld.fetch_add(static_cast<int64_t>(buffer.allocatedSize));
        if (context->blockCount.load() < index + 1) {
            context->blockCount.store(index + 1);
        }
        return static_cast<jlong>(buffer.allocatedSize);
    }
}

// Lets go of the first `count` blocks. Returns the bytes they held. The Java
// side calls it only when no mesh is left in them, so neither the render thread
// nor a worker uses them any more. A pass still on the GPU keeps what it reads
// alive by itself: its command buffer holds strong references to its buffers.
//
// Every function here that touches a Metal object does it inside an
// autorelease pool. The game's threads and the workers have none of their own,
// and Metal can leave a buffer in the thread's pool when it is used; without a
// pool of ours that buffer would live until the thread ends, which for a worker
// is when the game closes.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_releaseBlocks(JNIEnv*, jclass, jlong handle, jint count) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr) {
            return 0;
        }
        int64_t released = 0;
        for (int32_t i = 0; i < count && i < kMaxBlocks; i++) {
            if (context->blocks[i] != nil) {
                released += static_cast<int64_t>(context->blocks[i].allocatedSize);
                context->blocks[i] = nil;
            }
        }
        context->blockCount.store(0);
        context->bytesHeld.fetch_sub(released);
        return static_cast<jlong>(released);
    }
}

// Lets go of the draw tables that no pass is using. Render thread only, like
// drawPass, the only other code that touches a table. Returns the bytes released.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_releaseTables(JNIEnv*, jclass, jlong handle) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr) {
            return 0;
        }
        int64_t released = 0;
        for (int i = 0; i < kTableSlots; i++) {
            TableSlot& slot = context->tables[i];
            bool expected = false;
            if (slot.buffer != nil && slot.busy.compare_exchange_strong(expected, true)) {
                released += static_cast<int64_t>(slot.buffer.allocatedSize);
                slot.buffer = nil;
                slot.busy.store(false);
            }
        }
        context->bytesHeld.fetch_sub(released);
        return static_cast<jlong>(released);
    }
}

// Bytes of the Metal buffers the LOD holds: blocks, index buffer and draw tables.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_bytesHeld(JNIEnv*, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    return context == nullptr ? 0 : static_cast<jlong>(context->bytesHeld.load());
}

// The memory of a block, for the workers to write quads into.
JNIEXPORT jobject JNICALL Java_io_github_srjefers_olivine_metal_LodNative_blockMemory(JNIEnv* env, jclass, jlong handle, jint index) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr || index < 0 || index >= kMaxBlocks || context->blocks[index] == nil) {
            return nullptr;
        }
        id<MTLBuffer> buffer = context->blocks[index];
        return env->NewDirectByteBuffer(buffer.contents, static_cast<jlong>(buffer.length));
    }
}

// Encodes and commits one pass on the game's queue: clear colour and depth,
// draw every section in the list, store both. Returns at once.
//
// `frame` is a direct buffer: a FrameHeader, then drawCount DrawRecords.
// frameIndex tags the pass's GPU time for the benchmark; -1 means do not record.
// Returns the pass's serial number, which is positive, or a negative number
// when nothing was drawn.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_drawPass(
    JNIEnv* env, jclass, jlong handle, jlong colorTexturePointer, jlong depthTexturePointer, jobject frame, jint drawCount,
    jfloat clearRed, jfloat clearGreen, jfloat clearBlue, jfloat clearAlpha, jint frameIndex) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr || context->opaque == nil || context->clipped == nil || context->indices == nil || drawCount <= 0) {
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
        const uint8_t* bytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(frame));
        const jlong capacity = env->GetDirectBufferCapacity(frame);
        const size_t tableBytes = static_cast<size_t>(drawCount) * sizeof(DrawRecord);
        if (bytes == nullptr || capacity < static_cast<jlong>(sizeof(FrameHeader) + tableBytes)) {
            return -4;
        }
        const FrameHeader* header = reinterpret_cast<const FrameHeader*>(bytes);
        const DrawRecord* draws = reinterpret_cast<const DrawRecord*>(bytes + sizeof(FrameHeader));

        // The draw table goes to the GPU in a buffer of its own. A slot is
        // free again when the pass that used it has finished.
        TableSlot* slot = nullptr;
        for (int i = 0; i < kTableSlots; i++) {
            bool expected = false;
            if (context->tables[i].busy.compare_exchange_strong(expected, true)) {
                slot = &context->tables[i];
                break;
            }
        }
        id<MTLBuffer> table = slot != nullptr ? slot->buffer : nil;
        // A table made for this pass alone is counted until the pass has finished with it.
        int64_t ownTableBytes = 0;
        if (table == nil || table.length < tableBytes) {
            const NSUInteger length = tableBytes < 16384 ? 16384 : tableBytes * 2;
            table = [context->device newBufferWithLength:length options:MTLResourceStorageModeShared];
            if (table == nil) {
                if (slot != nullptr) {
                    slot->busy.store(false);
                }
                return -5;
            }
            table.label = @"Olivine draw table";
            context->bytesHeld.fetch_add(static_cast<int64_t>(table.allocatedSize));
            if (slot != nullptr) {
                if (slot->buffer != nil) {
                    context->bytesHeld.fetch_sub(static_cast<int64_t>(slot->buffer.allocatedSize));
                }
                slot->buffer = table;
            } else {
                ownTableBytes = static_cast<int64_t>(table.allocatedSize);
            }
        }
        memcpy(table.contents, draws, tableBytes);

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
        commandBuffer.label = @"Olivine LOD pass";
        id<MTLRenderCommandEncoder> encoder = [commandBuffer renderCommandEncoderWithDescriptor:pass];
        if (encoder == nil) {
            if (slot != nullptr) {
                slot->busy.store(false);
            }
            // No pass will finish with the table made for it alone, so it stops counting here.
            if (ownTableBytes != 0) {
                context->bytesHeld.fetch_sub(ownTableBytes);
            }
            return -6;
        }
        encoder.label = @"Olivine LOD";
        [encoder setDepthStencilState:context->depthState];
        // The Y flip in the matrix turns the quads' counter-clockwise faces clockwise.
        [encoder setFrontFacingWinding:MTLWindingClockwise];
        // Faces that look away are culled, unless the frame asks to see them, to show holes.
        [encoder setCullMode:(static_cast<int>(header->debug) & 2) != 0 ? MTLCullModeNone : MTLCullModeBack];
        [encoder setVertexBuffer:table offset:0 atIndex:1];
        [encoder setVertexBytes:header length:sizeof(FrameHeader) atIndex:2];
        [encoder setFragmentBytes:header length:sizeof(FrameHeader) atIndex:2];

        const int32_t blockCount = context->blockCount.load();
        int32_t boundBlock = -1;
        // A draw whose block is gone is skipped; the Java side never lists one.
        int32_t boundClipped = -1;
        for (jint i = 0; i < drawCount; i++) {
            const DrawRecord& draw = draws[i];
            if (draw.block < 0 || draw.block >= blockCount || draw.quadCount <= 0 || draw.firstQuad < 0
                || context->blocks[draw.block] == nil) {
                continue;
            }
            const int32_t isClipped = (draw.flags & kDrawClipped) != 0 ? 1 : 0;
            if (isClipped != boundClipped) {
                [encoder setRenderPipelineState:isClipped ? context->clipped : context->opaque];
                boundClipped = isClipped;
            }
            if (draw.block != boundBlock) {
                [encoder setVertexBuffer:context->blocks[draw.block] offset:0 atIndex:0];
                boundBlock = draw.block;
            }
            // The base vertex picks the first quad, so the same indices serve every draw.
            for (int32_t done = 0; done < draw.quadCount; done += kQuadsPerDraw) {
                const int32_t quads = draw.quadCount - done < kQuadsPerDraw ? draw.quadCount - done : kQuadsPerDraw;
                [encoder drawIndexedPrimitives:MTLPrimitiveTypeTriangle
                                    indexCount:static_cast<NSUInteger>(quads) * 6
                                     indexType:MTLIndexTypeUInt16
                                   indexBuffer:context->indices
                             indexBufferOffset:0
                                 instanceCount:1
                                    baseVertex:static_cast<NSInteger>(draw.firstQuad + done) * 4
                                  baseInstance:static_cast<NSUInteger>(i)];
            }
        }
        [encoder endEncoding];

        const int64_t serial = context->committed.fetch_add(1) + 1;
        const bool loadOn = context->load != nil;
        if (loadOn) {
            [commandBuffer encodeSignalEvent:context->passDone value:static_cast<uint64_t>(serial)];
        }
        const bool countAsFailed = context->failNext.exchange(false);
        [commandBuffer addCompletedHandler:^(id<MTLCommandBuffer> finished) {
            if (finished.status == MTLCommandBufferStatusError || countAsFailed) {
                // Java reads the count every frame and turns the LOD off; the text is for the log.
                if (!context->failureClaimed.exchange(true)) {
                    NSError* error = finished.error;
                    NSString* text = error != nil
                        ? [NSString stringWithFormat:@"%@ (%@ %ld)", error.localizedDescription, error.domain, static_cast<long>(error.code)]
                        : countAsFailed ? @"counted as failed by olivine.debug.failPass" : @"Metal gave no reason";
                    context->failure = text.UTF8String;
                    context->failureReady.store(true);
                }
                context->failed.fetch_add(1, std::memory_order_relaxed);
            }
            context->completed.fetch_add(1, std::memory_order_relaxed);
            const int64_t gpuNs = static_cast<int64_t>((finished.GPUEndTime - finished.GPUStartTime) * 1e9);
            if (loadOn) {
                const int32_t ring = static_cast<int32_t>(serial % kLoadRing);
                context->passStartNs[ring].store(static_cast<int64_t>(finished.GPUStartTime * 1e9));
                context->passStartSerial[ring].store(serial);
                checkLoadPair(context, serial);
            }
            if (frameIndex >= 0 && frameIndex < context->gpuCapacity) {
                context->gpuNs[frameIndex].store(gpuNs, std::memory_order_relaxed);
            }
            context->statSumNs.fetch_add(gpuNs, std::memory_order_relaxed);
            context->statCount.fetch_add(1, std::memory_order_relaxed);
            int64_t longest = context->statMaxNs.load(std::memory_order_relaxed);
            while (longest < gpuNs && !context->statMaxNs.compare_exchange_weak(longest, gpuNs)) {
            }
            // Passes finish in the order they were committed, but be exact about it.
            int64_t seen = context->completedSerial.load();
            while (seen < serial && !context->completedSerial.compare_exchange_weak(seen, serial)) {
            }
            if (slot != nullptr) {
                slot->busy.store(false);
            }
            if (ownTableBytes != 0) {
                context->bytesHeld.fetch_sub(ownTableBytes);
            }
        }];
        [commandBuffer commit];
        if (loadOn) {
            commitLoad(context, serial);
        }
        return static_cast<jlong>(serial);
    }
}

// The serial number of the newest pass the GPU has finished; 0 before the first.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_completedSerial(JNIEnv*, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    return context == nullptr ? 0 : static_cast<jlong>(context->completedSerial.load());
}

// How many passes the GPU has finished with an error. Read every frame: one load, nothing else.
JNIEXPORT jlong JNICALL Java_io_github_srjefers_olivine_metal_LodNative_failedPasses(JNIEnv*, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    return context == nullptr ? 0 : static_cast<jlong>(context->failed.load(std::memory_order_relaxed));
}

// What Metal said about the first pass that failed, or null when none has or the text is not written yet.
JNIEXPORT jstring JNICALL Java_io_github_srjefers_olivine_metal_LodNative_passFailure(JNIEnv* env, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    if (context == nullptr || !context->failureReady.load()) {
        return nullptr;
    }
    return env->NewStringUTF(context->failure.c_str());
}

// Debug: the next pass drawn is counted as failed when the GPU has finished it.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_LodNative_failNextPass(JNIEnv*, jclass, jlong handle) {
    LodContext* context = contextOf(handle);
    if (context != nullptr) {
        context->failNext.store(true);
    }
}

// Copies the recorded GPU times, one per frame index, into `out`.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_LodNative_gpuTimes(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    LodContext* context = contextOf(handle);
    if (context == nullptr) {
        return;
    }
    const jsize length = env->GetArrayLength(out);
    for (jsize i = 0; i < length; i++) {
        const jlong value = i < context->gpuCapacity ? context->gpuNs[i].load(std::memory_order_relaxed) : -1;
        env->SetLongArrayRegion(out, i, 1, &value);
    }
}

// GPU time of the passes finished since the last call: sum, count, longest.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_LodNative_takeGpuStats(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    LodContext* context = contextOf(handle);
    if (context == nullptr || env->GetArrayLength(out) < 3) {
        return;
    }
    const jlong values[3] = {
        context->statSumNs.exchange(0, std::memory_order_relaxed),
        context->statCount.exchange(0, std::memory_order_relaxed),
        context->statMaxNs.exchange(0, std::memory_order_relaxed),
    };
    env->SetLongArrayRegion(out, 0, 3, values);
}

// Passes committed, completed and failed so far, in that order.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_LodNative_passCounts(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    LodContext* context = contextOf(handle);
    if (context == nullptr || env->GetArrayLength(out) < 3) {
        return;
    }
    const jlong values[3] = {
        context->committed.load(std::memory_order_relaxed),
        context->completed.load(std::memory_order_relaxed),
        context->failed.load(std::memory_order_relaxed),
    };
    env->SetLongArrayRegion(out, 0, 3, values);
}

// Debug: compiles the load and switches it on, with this many iterations per
// thread. Slow; off the render thread, before the first pass. Returns whether it is on.
JNIEXPORT jboolean JNICALL Java_io_github_srjefers_olivine_metal_LodNative_startGpuLoad(JNIEnv*, jclass, jlong handle, jint iterations) {
    @autoreleasepool {
        LodContext* context = contextOf(handle);
        if (context == nullptr || iterations <= 0) {
            return JNI_FALSE;
        }
        NSError* error = nil;
        id<MTLLibrary> library = [context->device newLibraryWithSource:kLoadSource options:nil error:&error];
        id<MTLFunction> function = library != nil ? [library newFunctionWithName:@"gpu_load"] : nil;
        id<MTLComputePipelineState> pipeline = function != nil
            ? [context->device newComputePipelineStateWithFunction:function error:&error] : nil;
        id<MTLBuffer> out = [context->device newBufferWithLength:kLoadThreads * sizeof(float) options:MTLResourceStorageModePrivate];
        id<MTLEvent> event = [context->device newEvent];
        if (pipeline == nil || out == nil || event == nil) {
            return JNI_FALSE;
        }
        for (int32_t i = 0; i < kLoadRing; i++) {
            context->loadEndSerial[i].store(-1);
            context->passStartSerial[i].store(-1);
            context->pairChecked[i].store(-1);
        }
        context->loadOut = out;
        context->passDone = event;
        context->loadIterations = static_cast<uint32_t>(iterations);
        context->load = pipeline;
        return JNI_TRUE;
    }
}

// Debug: the GPU time of the last load finished, or -1, and how many passes began before the load ahead of them ended.
JNIEXPORT void JNICALL Java_io_github_srjefers_olivine_metal_LodNative_loadStats(JNIEnv* env, jclass, jlong handle, jlongArray out) {
    LodContext* context = contextOf(handle);
    if (context == nullptr || env->GetArrayLength(out) < 2) {
        return;
    }
    const jlong values[2] = {
        context->load != nil ? context->lastLoadNs.load(std::memory_order_relaxed) : -1,
        context->load != nil ? context->loadOverlaps.load(std::memory_order_relaxed) : -1,
    };
    env->SetLongArrayRegion(out, 0, 2, values);
}

}  // extern "C"
