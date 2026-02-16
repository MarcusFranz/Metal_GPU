#include <jni.h>
#include <jawt.h>
#include <jawt_md.h>
#include <climits>
#include <cmath>
#include <ctype.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <stdarg.h>

#include <dispatch/dispatch.h>
#include <Metal/Metal.h>

#import <Foundation/Foundation.h>
#import <QuartzCore/CAMetalLayer.h>
#import <QuartzCore/QuartzCore.h>

#include <chrono>
#include <mutex>
#include <new>
#include <string>
#include <unordered_map>
#include <unordered_set>

struct MetalContext
{
	CALayer *hostLayer;
	CAMetalLayer *layer;
	id<MTLDevice> device;
	id<MTLCommandQueue> commandQueue;
	id<MTLRenderPipelineState> uiPipelineState;
	id<MTLLibrary> uiLibrary;
	id<MTLRenderPipelineState> sceneTrianglePipelineState;
	id<MTLLibrary> sceneTriangleLibrary;
	id<MTLRenderPipelineState> sceneTerrainPipelineState;
	id<MTLRenderPipelineState> sceneTerrainDepthWritePipelineState;
	id<MTLLibrary> sceneTerrainLibrary;
	id<MTLRenderPipelineState> sceneRayTracingPipelineState;
	id<MTLLibrary> sceneRayTracingLibrary;
	id<MTLIntersectionFunctionTable> sceneRayTracingIntersectionFunctionTable;
	id<MTLTexture> sceneTerrainTextureArray;
	id<MTLSamplerState> sceneTerrainSamplerState;
	id<MTLTexture> uiTexture;
	id<MTLSamplerState> uiSamplerState;
	id<MTLBuffer> sceneTerrainVertexBuffer;
	id<MTLAccelerationStructure> sceneRayTracingAccelerationStructure;
	id<MTLBuffer> sceneRayTracingScratchBuffer;
	id<MTLTexture> sceneDepthTexture;
	id<MTLDepthStencilState> sceneDepthStencilState;
	id<MTLDepthStencilState> sceneDepthReadOnlyStencilState;
	dispatch_semaphore_t inflightSemaphore;
	jobject canvasGlobalRef;
	int widthPixels;
	int heightPixels;
	float scaleX;
	float scaleY;
	int insetOffsetX;
	int insetOffsetY;
	int uiTextureWidth;
	int uiTextureHeight;
	int sceneDepthTextureWidth;
	int sceneDepthTextureHeight;
	int sceneTerrainTextureSliceCount;
	int sceneTerrainTextureAtlasVersion;
	NSUInteger sceneTerrainVertexCapacityBytes;
	NSUInteger sceneRayTracingAccelerationStructureBytes;
	NSUInteger sceneRayTracingScratchBytes;
	NSUInteger sceneRayTracingTriangleCapacity;
	id<MTLBuffer> uiStagingBuffers[3];
	NSUInteger uiStagingCapacityBytes;
	NSUInteger uiStagingRingIndex;
	bool uiTextureUseStagedUpload;
	bool uiStagingBufferFailureLogged;
	bool uiStagingUploadFailureLogged;
	bool uiTextureFailureLogged;
	bool uiPipelineFailureLogged;
	bool sceneTrianglePipelineFailureLogged;
	bool sceneTerrainPipelineFailureLogged;
	bool sceneTerrainUploadFailureLogged;
	bool sceneRayTracingPipelineFailureLogged;
	bool sceneRayTracingBuildFailureLogged;
	bool sceneDepthFailureLogged;
	bool uiUploadFailureLogged;
	bool uiSamplerFailureLogged;
	bool sceneRayTracingSupportChecked;
	bool sceneRayTracingSupported;
	bool sceneRayTracingSupportLogged;
	bool sceneRayTracingUnsupportedLogged;

	uint64_t totalFrames;
	uint64_t nextDrawableNilCount;
	uint64_t invalidUiPayloadCount;
	uint64_t stagedAttemptCount;
	uint64_t stagedUploadSuccessCount;
	uint64_t stagedUploadFailCount;
	uint64_t stagedDrawSuccessCount;
	uint64_t stagedDrawFailCount;
	uint64_t replaceDrawSuccessCount;
	uint64_t replaceDrawFailCount;
	uint64_t sceneTriangleAttemptCount;
	uint64_t sceneTriangleSuccessCount;
	uint64_t sceneTriangleFailCount;
	uint64_t sceneTerrainAttemptCount;
	uint64_t sceneTerrainSuccessCount;
	uint64_t sceneTerrainFailCount;
	uint64_t sceneRayTracingAttemptCount;
	uint64_t sceneRayTracingSuccessCount;
	uint64_t sceneRayTracingFailCount;
	uint64_t clearOnlyFrameCount;
	uint64_t drawableTextureNilCount;
	uint64_t commandBufferNilCount;
	uint64_t renderPassDescriptorNilCount;
	uint64_t encoderNilCount;
	uint64_t contentsChangedSignalCount;
	uint64_t contentsChangedMissCount;
	uint32_t consecutiveStagedFailures;
	uint32_t stagedCooldownFramesRemaining;
	uint64_t layerRepairChecks;
	uint64_t layerRepairAttempts;
	uint64_t layerRepairSuccesses;
	uint64_t layerVisibilityRepairs;
	bool contentsChangedAvailabilityLogged;
	bool contentsChangedSupported;
	bool followDisplayRefresh;
	uint64_t presentCount;
	uint64_t presentWindowFrames;
	uint64_t presentWindowStartNanos;
	uint64_t lastPresentNanos;
	double presentFps;
	double presentFrameMs;
	double nativeFrameMs;
	double nativeSceneMs;
	double nativeUiUploadMs;
	double nativeUiDrawMs;
};

@protocol CanSetContentsChanged
-(void)setContentsChanged;
@end

static const char *kUiShaderSource =
"\n#include <metal_stdlib>\n"
"using namespace metal;\n\n"
"struct UiVertexOut\n"
"{\n"
"    float4 position [[position]];\n"
"    float2 texCoord;\n"
"};\n\n"
"vertex UiVertexOut uiFullscreenVertex(uint vid [[vertex_id]])\n"
"{\n"
"    const float2 positions[3] = {\n"
"        float2(-1.0, -1.0),\n"
"        float2(3.0, -1.0),\n"
"        float2(-1.0, 3.0)\n"
"    };\n"
"    const float2 texCoords[3] = {\n"
"        float2(0.0, 1.0),\n"
"        float2(2.0, 1.0),\n"
"        float2(0.0, -1.0)\n"
"    };\n"

"    UiVertexOut out;\n"
"    out.position = float4(positions[vid], 0.0, 1.0);\n"
"    out.texCoord = texCoords[vid];\n"
"    return out;\n"
"}\n\n"
"fragment half4 uiFullscreenFragment(UiVertexOut in [[stage_in]],\n"
"                                   texture2d<half> uiTexture [[texture(0)]],\n"
"                                   sampler uiSampler [[sampler(0)]],\n"
"                                   constant float4 &overlayColor [[buffer(0)]],\n"
"                                   constant float4 &markerParams [[buffer(1)]],\n"
"                                   constant float4 &uiCompositeParams [[buffer(2)]])\n"
"{\n"
"    float2 uv = clamp(in.texCoord, float2(0.0), float2(1.0));\n"
"    half4 color = uiTexture.sample(uiSampler, uv);\n"
"    half4 tint = half4(overlayColor);\n"
"    half overlayA = saturate(tint.a);\n"
"    half3 rgb = mix(color.rgb, tint.rgb, overlayA);\n"
"    color = half4(rgb, color.a);\n"
"\n"
"    if (markerParams.x > 0.5)\n"
"    {\n"
"        float2 p = in.position.xy;\n"
"        float markerSize = max(8.0, markerParams.y);\n"
"        float cellSize = max(2.0, markerParams.z);\n"
"        uint phase = uint(markerParams.w);\n"
"        bool inMarker = (p.x >= 0.0 && p.y >= 0.0 && p.x < markerSize && p.y < markerSize);\n"
"        if (inMarker)\n"
"        {\n"
"            uint cx = uint(p.x / cellSize);\n"
"            uint cy = uint(p.y / cellSize);\n"
"            bool checkerA = (((cx + cy + phase) & 1u) == 0u);\n"
"            half3 markerColor = checkerA ? half3(1.0, 0.0, 1.0) : half3(0.0, 1.0, 1.0);\n"
"            color.rgb = mix(color.rgb, markerColor, half(0.92));\n"
"            color.a = half(1.0);\n"
"\n"
"            bool border = (p.x < 2.0 || p.y < 2.0 || p.x >= markerSize - 2.0 || p.y >= markerSize - 2.0);\n"
"            if (border)\n"
"            {\n"
"                color.rgb = half3(1.0, 1.0, 0.0);\n"
"            }\n"
"        }\n"
"    }\n"
"\n"
"    if (uiCompositeParams.x > 0.5)\n"
"    {\n"
"        half peak = max(color.r, max(color.g, color.b));\n"
"        bool exactBlackKey = (color.a > half(0.99h)) && (peak <= half(0.002h));\n"
"        if (exactBlackKey)\n"
"        {\n"
"            color.a = half(0.0h);\n"
"        }\n"
"    }\n"
"\n"
"    return color;\n"
"}\n";

static const char *kSceneTestTriangleShaderSource =
"\n#include <metal_stdlib>\n"
"using namespace metal;\n\n"
"struct SceneTestTriangleVertexOut\n"
"{\n"
"    float4 position [[position]];\n"
"    float4 color;\n"
"};\n\n"
"vertex SceneTestTriangleVertexOut sceneTestTriangleVertex(uint vid [[vertex_id]])\n"
"{\n"
"    const float4 positions[3] = {\n"
"        float4(0.0, 0.45, 0.0, 1.0),\n"
"        float4(-0.45, -0.45, 0.0, 1.0),\n"
"        float4(0.45, -0.45, 0.0, 1.0)\n"
"    };\n"
"    const float4 colors[3] = {\n"
"        float4(1.0, 0.2, 0.2, 1.0),\n"
"        float4(0.2, 1.0, 0.2, 1.0),\n"
"        float4(0.2, 0.2, 1.0, 1.0)\n"
"    };\n"
"    SceneTestTriangleVertexOut out;\n"
"    out.position = positions[vid];\n"
"    out.color = colors[vid];\n"
"    return out;\n"
"}\n\n"
"fragment float4 sceneTestTriangleFragment(SceneTestTriangleVertexOut in [[stage_in]])\n"
"{\n"
"    return in.color;\n"
"}\n";

static const char *kSceneTerrainShaderSource =
"\n#include <metal_stdlib>\n"
"using namespace metal;\n\n"
"struct SceneTerrainVertexIn\n"
"{\n"
"    float3 localPos [[attribute(0)]];\n"
"    float2 uv [[attribute(1)]];\n"
"    float textureSlot [[attribute(2)]];\n"
"    float depthBias [[attribute(3)]];\n"
"    float4 color [[attribute(4)]];\n"
"};\n\n"
"struct SceneTerrainVertexOut\n"
"{\n"
"    float4 position [[position]];\n"
"    float2 uv;\n"
"    float textureSlot;\n"
"    float4 color;\n"
"};\n\n"
"vertex SceneTerrainVertexOut sceneTerrainVertex(SceneTerrainVertexIn in [[stage_in]],\n"
"                                               constant float4 *sceneCameraParams [[buffer(1)]])\n"
"{\n"
"    SceneTerrainVertexOut out;\n"
"    float4 p0 = sceneCameraParams[0]; // cameraX, cameraY, cameraZ, scale\n"
"    float4 p1 = sceneCameraParams[1]; // sinYaw, cosYaw, sinPitch, cosPitch\n"
"    float4 p2 = sceneCameraParams[2]; // viewportWidth, viewportHeight, nearClip, depthNear\n"
"    float4 p3 = sceneCameraParams[3]; // depthScale, reserved, reserved, reserved\n"
"\n"
"    float dx = in.localPos.x - p0.x;\n"
"    float dy = in.localPos.y - p0.y;\n"
"    float dz = in.localPos.z - p0.z;\n"
"\n"
"    float xYaw = (dx * p1.y) + (dy * p1.x);\n"
"    float yYaw = (dy * p1.y) - (dx * p1.x);\n"
"    float zPitch = (dz * p1.w) - (yYaw * p1.z);\n"
"    float cameraDepth = (yYaw * p1.w) + (dz * p1.z);\n"
"\n"
"    if (!isfinite(cameraDepth))\n"
"    {\n"
"        out.position = float4(2.0, 2.0, 2.0, 1.0);\n"
"        out.uv = in.uv;\n"
"        out.textureSlot = in.textureSlot;\n"
"        out.color = in.color;\n"
"        return out;\n"
"    }\n"
"    float invViewportWidth = (p2.x > 0.0) ? (1.0 / p2.x) : 1.0;\n"
"    float invViewportHeight = (p2.y > 0.0) ? (1.0 / p2.y) : 1.0;\n"
"    float clipW = cameraDepth;\n"
"    float clipX = (xYaw * p0.w) * (2.0 * invViewportWidth);\n"
"    float clipY = -(zPitch * p0.w) * (2.0 * invViewportHeight);\n"
"    float depth01 = 1.0 - clamp((cameraDepth - p2.z) / max(p3.x, 1.0), 0.0, 1.0);\n"
"    float clipZ = depth01 * clipW;\n"
"    clipZ += in.depthBias / 128.0;\n"
"\n"
"    out.position = float4(clipX, clipY, clipZ, clipW);\n"
"    out.uv = in.uv;\n"
"    out.textureSlot = in.textureSlot;\n"
"    out.color = in.color;\n"
"    return out;\n"
"}\n\n"
"fragment half4 sceneTerrainFragment(SceneTerrainVertexOut in [[stage_in]],\n"
"                                    texture2d_array<half> terrainTexture [[texture(0)]],\n"
"                                    sampler terrainSampler [[sampler(0)]],\n"
"                                    constant float4 &atlasParams [[buffer(0)]],\n"
"                                    constant float4 &passParams [[buffer(1)]])\n"
"{\n"
"    uint sliceCount = max((uint) atlasParams.x, 1u);\n"
"    float maxSlice = (float) (sliceCount - 1u);\n"
"    float signedTextureSlot = in.textureSlot;\n"
"    bool alphaCutoutTexture = (signedTextureSlot < 0.0);\n"
"    uint textureIndex = (uint) clamp(round(abs(signedTextureSlot)), 0.0, maxSlice);\n"
"    half4 texel = terrainTexture.sample(terrainSampler, in.uv, textureIndex);\n"
"    half3 vertexColor = saturate(half3(in.color.rgb));\n"
"    half3 litColor = vertexColor;\n"
"    half outAlpha = saturate(half(in.color.a));\n"
"    if (textureIndex > 0u)\n"
"    {\n"
"        // Many terrain textures are authored with sparse/zero alpha; treat near-zero alpha as opaque.\n"
"        half texAlpha = texel.a;\n"
"        if (!alphaCutoutTexture && texAlpha < half(0.10h))\n"
"        {\n"
"            texAlpha = half(1.0h);\n"
"        }\n"
"        if (alphaCutoutTexture)\n"
"        {\n"
"            half peak = max(texel.r, max(texel.g, texel.b));\n"
"            half valley = min(texel.r, min(texel.g, texel.b));\n"
"            half chroma = peak - valley;\n"
"            bool matteBlack = (peak < half(0.03h));\n"
"            bool matteWhite = (valley > half(0.94h) && chroma < half(0.06h));\n"
"            bool hasMeaningfulAlpha = (texAlpha > half(0.05h) && texAlpha < half(0.98h));\n"
"            if (!hasMeaningfulAlpha)\n"
"            {\n"
"                // Many legacy cutout textures encode transparency via color key, not alpha.\n"
"                texAlpha = half(1.0h);\n"
"            }\n"
"            if (matteBlack)\n"
"            {\n"
"                texAlpha = half(0.0h);\n"
"            }\n"
"            else if (matteWhite)\n"
"            {\n"
"                texAlpha = half(0.0h);\n"
"            }\n"
"        }\n"
"        litColor = saturate(texel.rgb * vertexColor);\n"
"        outAlpha *= texAlpha;\n"
"    }\n"
"    half opaquePassCutoff = alphaCutoutTexture ? half(0.35h) : half(0.995h);\n"
"    uint renderPass = (uint) passParams.x;\n"
"    if (renderPass == 0u)\n"
"    {\n"
"        if (outAlpha < opaquePassCutoff)\n"
"        {\n"
"            discard_fragment();\n"
"        }\n"
"        return half4(litColor, half(1.0));\n"
"    }\n"
"    if (outAlpha >= opaquePassCutoff)\n"
"    {\n"
"        discard_fragment();\n"
"    }\n"
"    return half4(litColor, outAlpha);\n"
"}\n";

static const char *kSceneHardwareRayTracingShaderSource =
"\n#include <metal_stdlib>\n"
"\n#include <metal_raytracing>\n"
"using namespace metal;\n"
"using namespace raytracing;\n\n"
"struct SceneRayTracingVertexOut\n"
"{\n"
"    float4 position [[position]];\n"
"    float2 ndc;\n"
"};\n\n"
"vertex SceneRayTracingVertexOut sceneRayTracingVertex(uint vid [[vertex_id]])\n"
"{\n"
"    const float2 positions[3] = {\n"
"        float2(-1.0, -1.0),\n"
"        float2(3.0, -1.0),\n"
"        float2(-1.0, 3.0)\n"
"    };\n"
"    SceneRayTracingVertexOut out;\n"
"    out.position = float4(positions[vid], 0.0, 1.0);\n"
"    out.ndc = positions[vid];\n"
"    return out;\n"
"}\n\n"
"fragment half4 sceneRayTracingFragment(SceneRayTracingVertexOut in [[stage_in]],\n"
"                                       primitive_acceleration_structure sceneAs [[buffer(0)]],\n"
"                                       intersection_function_table<triangle_data> sceneIft [[buffer(1)]],\n"
"                                       constant float4 &clearColor [[buffer(2)]])\n"
"{\n"
"    ray queryRay;\n"
"    queryRay.origin = float3(in.ndc, -1.0);\n"
"    queryRay.direction = float3(0.0, 0.0, 1.0);\n"
"    queryRay.min_distance = 0.0001;\n"
"    queryRay.max_distance = 4.0;\n"
"\n"
"    intersector<triangle_data> tracer;\n"
"    tracer.assume_geometry_type(geometry_type::triangle);\n"
"    auto hit = tracer.intersect(queryRay, sceneAs, sceneIft);\n"
"    if (hit.type == intersection_type::none)\n"
"    {\n"
"        return half4(half3(clearColor.rgb), half(1.0));\n"
"    }\n"
"\n"
"    float normalizedDepth = clamp(hit.distance * 0.55, 0.0, 1.0);\n"
"    float shade = 1.0 - normalizedDepth;\n"
"    half3 color = half3(0.10 + 0.80 * shade, 0.20 + 0.65 * shade, 0.35 + 0.50 * shade);\n"
"    return half4(color, half(1.0));\n"
"}\n";

static std::mutex gContextLock;
static std::unordered_set<MetalContext *> gLiveContexts;
static std::mutex gWarningThrottleLock;
static std::unordered_map<std::string, long long> gWarningThrottleState;
static const long long kWarningThrottleIntervalNanos = 5LL * 1000LL * 1000LL * 1000LL;
static const NSUInteger kUiStagingBufferCount = 3;
static const NSUInteger kUiBytesPerPixel = 4;
static const NSUInteger kSceneTerrainVertexFloats = 11;
static const NSUInteger kSceneTerrainCameraParamFloats = 16;
static const NSUInteger kSceneTerrainTextureSliceSize = 64;
static const NSUInteger kSceneTerrainTextureSlicePixels =
	kSceneTerrainTextureSliceSize * kSceneTerrainTextureSliceSize;
static const NSUInteger kSceneTerrainTextureSliceBytes =
	kSceneTerrainTextureSlicePixels * kUiBytesPerPixel;
static const NSUInteger kSceneTerrainMaxTextureSlices = 128;

static bool AttachLayerToCanvas(JNIEnv *env, MetalContext *context, jobject canvas, CALayer *layer);
static void RunOnMainThreadSync(dispatch_block_t block);
static bool UpdateLayerFrameFromCanvas(JNIEnv *env, MetalContext *context, jobject canvas);
static void SignalSurfaceLayerContentsChanged(MetalContext *context);
static void ConfigurePresentationMode(MetalContext *context, bool followDisplayRefresh);
static void UpdatePresentTimingMetrics(MetalContext *context);
static void UpdateNativeTimingMetrics(MetalContext *context, uint64_t totalFrameNanos,
	uint64_t sceneNanos, uint64_t uiUploadNanos, uint64_t uiDrawNanos);
static bool SupportsHardwareRayTracing(MetalContext *context);
static bool EnsureSceneHardwareRayTracingPipeline(MetalContext *context);
static bool UploadSceneTerrainVertexData(MetalContext *context, JNIEnv *env, jfloatArray sceneVertices, jint sceneVertexCount);
static bool BuildSceneHardwareRayTracingAccelerationStructure(MetalContext *context, id<MTLCommandBuffer> commandBuffer,
	jint sceneVertexCount);
static bool RenderSceneHardwareRayTracingPass(MetalContext *context, id<MTLRenderCommandEncoder> encoder, MTLClearColor clearColor);
static void LogLine(const char *level, const char *fmt, ...);

static bool IsManualFrameGeometryEnabled()
{
	static int cached = -1;
	if (cached != -1)
	{
		return cached == 1;
	}

	const char *value = getenv("RUNELITE_METAL_MANUAL_FRAME_GEOMETRY");
	if (value == nullptr)
	{
		// Default to JAWT-managed layer geometry to avoid fighting SurfaceLayers placement.
		cached = 0;
		return false;
	}

	std::string normalized(value);
	for (char &c : normalized)
	{
		c = (char) ::tolower((unsigned char) c);
	}

	cached = (normalized == "0" || normalized == "false" || normalized == "no" || normalized == "off") ? 0 : 1;
	return cached == 1;
}

static bool IsForceFrontmostLayerEnabled()
{
	static int cached = -1;
	if (cached != -1)
	{
		return cached == 1;
	}

	const char *value = getenv("RUNELITE_METAL_FORCE_FRONTMOST");
	if (value == nullptr)
	{
		// Default to frontmost ordering to avoid accidental occlusion by sibling layers.
		cached = 1;
		return true;
	}

	std::string normalized(value);
	for (char &c : normalized)
	{
		c = (char) ::tolower((unsigned char) c);
	}

	cached = (normalized == "0" || normalized == "false" || normalized == "no" || normalized == "off") ? 0 : 1;
	return cached == 1;
}

static bool IsCornerProofMarkerEnabled()
{
	static int cached = -1;
	if (cached != -1)
	{
		return cached == 1;
	}

	const char *value = getenv("RUNELITE_METAL_CORNER_MARKER");
	if (value == nullptr)
	{
		// Disabled by default now that bring-up visibility has been validated.
		cached = 0;
		return false;
	}

	std::string normalized(value);
	for (char &c : normalized)
	{
		c = (char) ::tolower((unsigned char) c);
	}

	cached = (normalized == "0" || normalized == "false" || normalized == "no" || normalized == "off") ? 0 : 1;
	return cached == 1;
}

static bool IsSceneDebugTriangleOverlayEnabled()
{
	static int cached = -1;
	if (cached != -1)
	{
		return cached == 1;
	}

	const char *value = getenv("RUNELITE_METAL_SCENE_DEBUG_TRIANGLE");
	if (value == nullptr)
	{
		// Disabled by default for normal native terrain presentation.
		cached = 0;
		return false;
	}

	std::string normalized(value);
	for (char &c : normalized)
	{
		c = (char) ::tolower((unsigned char) c);
	}

	cached = (normalized == "0" || normalized == "false" || normalized == "no" || normalized == "off") ? 0 : 1;
	return cached == 1;
}

static void SignalSurfaceLayerContentsChanged(MetalContext *context)
{
	if (context == nullptr || context->layer == nil)
	{
		return;
	}

	RunOnMainThreadSync(^
		{
			CALayer *targetLayer = (context->hostLayer != nil) ? context->hostLayer : (CALayer *) context->layer;
			if (targetLayer == nil)
			{
				++context->contentsChangedMissCount;
				return;
			}

			const SEL selector = @selector(setContentsChanged);
			const bool supported = [targetLayer respondsToSelector:selector];
			if (!context->contentsChangedAvailabilityLogged)
			{
				context->contentsChangedAvailabilityLogged = true;
				context->contentsChangedSupported = supported;
				LogLine("INFO", "Surface layer setContentsChanged support: %s", supported ? "yes" : "no");
			}

			if (supported)
			{
				[(id<CanSetContentsChanged>) targetLayer setContentsChanged];
				++context->contentsChangedSignalCount;
			}
			else
			{
				++context->contentsChangedMissCount;
			}
		});
}

static void LogLine(const char *level, const char *fmt, ...)
{
	va_list args;
	va_start(args, fmt);
	fprintf(stderr, "[metal-gpu][%s] ", level);
	vfprintf(stderr, fmt, args);
	fprintf(stderr, "\n");
	va_end(args);
}

static long long NowNanos()
{
	return (long long) std::chrono::duration_cast<std::chrono::nanoseconds>(
		std::chrono::steady_clock::now().time_since_epoch()).count();
}

static bool ShouldLogWarning(const char *warningKey)
{
	if (warningKey == nullptr || warningKey[0] == '\0')
	{
		return false;
	}

	const long long now = NowNanos();
	const long long cutoff = now - kWarningThrottleIntervalNanos;
	std::lock_guard<std::mutex> lock(gWarningThrottleLock);
	auto &lastNanos = gWarningThrottleState[warningKey];
	if (lastNanos > cutoff)
	{
		return false;
	}

	lastNanos = now;
	return true;
}

static void LogThrottled(const char *level, const char *warningKey, const char *fmt, ...)
{
	if (!ShouldLogWarning(warningKey))
	{
		return;
	}

	va_list args;
	va_start(args, fmt);
	fprintf(stderr, "[metal-gpu][%s] ", level);
	vfprintf(stderr, fmt, args);
	fprintf(stderr, "\n");
	va_end(args);
}

static const char *CommandBufferStatusToString(MTLCommandBufferStatus status)
{
	switch (status)
	{
		case MTLCommandBufferStatusNotEnqueued:
			return "NotEnqueued";
		case MTLCommandBufferStatusEnqueued:
			return "Enqueued";
		case MTLCommandBufferStatusCommitted:
			return "Committed";
		case MTLCommandBufferStatusScheduled:
			return "Scheduled";
		case MTLCommandBufferStatusCompleted:
			return "Completed";
		case MTLCommandBufferStatusError:
			return "Error";
		default:
			return "Unknown";
	}
}

static void LogOnce(const char *level, bool *logged, const char *fmt, ...)
{
	if (*logged)
	{
		return;
	}

	*logged = true;

	va_list args;
	va_start(args, fmt);
	fprintf(stderr, "[metal-gpu][%s] ", level);
	vfprintf(stderr, fmt, args);
	fprintf(stderr, "\n");
	va_end(args);
}

static bool IsWindowLayerFallbackEnabled()
{
	static int cached = -1;
	if (cached != -1)
	{
		return cached == 1;
	}

	const char *value = getenv("RUNELITE_METAL_WINDOW_LAYER_FALLBACK");
	if (value == nullptr)
	{
		// Keep fallback disabled by default; enabling it is an explicit experiment.
		cached = 0;
		return false;
	}

	std::string normalized(value);
	for (char &c : normalized)
	{
		c = (char) ::tolower((unsigned char) c);
	}

	cached = (normalized == "0" || normalized == "false" || normalized == "no" || normalized == "off") ? 0 : 1;
	return cached == 1;
}

static void RunOnMainThreadSync(dispatch_block_t block)
{
	if ([NSThread isMainThread])
	{
		block();
		return;
	}

	dispatch_sync(dispatch_get_main_queue(), block);
}

static void ConfigurePresentationMode(MetalContext *context, bool followDisplayRefresh)
{
	if (context == nullptr || context->layer == nil)
	{
		return;
	}

	RunOnMainThreadSync(^
	{
		context->layer.displaySyncEnabled = followDisplayRefresh ? YES : NO;
		context->layer.presentsWithTransaction = NO;
	});

	context->followDisplayRefresh = followDisplayRefresh;
	LogLine("INFO", "Present pacing configured: displaySyncEnabled=%d presentsWithTransaction=0",
		followDisplayRefresh ? 1 : 0);
}

static void UpdatePresentTimingMetrics(MetalContext *context)
{
	if (context == nullptr)
	{
		return;
	}

	const uint64_t nowNanos = static_cast<uint64_t>(NowNanos());
	if (context->lastPresentNanos > 0 && nowNanos > context->lastPresentNanos)
	{
		double frameMs = (double) (nowNanos - context->lastPresentNanos) / 1000000.0;
		if (!std::isfinite(frameMs) || frameMs <= 0.0)
		{
			frameMs = 0.0;
		}
		if (frameMs > 0.0)
		{
			if (context->presentFrameMs <= 0.0 || !std::isfinite(context->presentFrameMs))
			{
				context->presentFrameMs = frameMs;
			}
			else
			{
				context->presentFrameMs = (context->presentFrameMs * 0.90) + (frameMs * 0.10);
			}
		}
	}
	context->lastPresentNanos = nowNanos;
	context->presentCount++;

	if (context->presentWindowStartNanos == 0)
	{
		context->presentWindowStartNanos = nowNanos;
	}
	context->presentWindowFrames++;

	const uint64_t elapsedNanos = nowNanos - context->presentWindowStartNanos;
	if (elapsedNanos >= 250000000ULL)
	{
		context->presentFps = ((double) context->presentWindowFrames * 1000000000.0)
			/ (double) (elapsedNanos == 0 ? 1ULL : elapsedNanos);
		context->presentWindowStartNanos = nowNanos;
		context->presentWindowFrames = 0;
	}
}

static void UpdateSmoothedMetric(double *metric, uint64_t nanos)
{
	if (metric == nullptr)
	{
		return;
	}

	const double sampleMs = (double) nanos / 1000000.0;
	if (!std::isfinite(sampleMs) || sampleMs <= 0.0)
	{
		*metric = 0.0;
		return;
	}

	if (*metric <= 0.0 || !std::isfinite(*metric))
	{
		*metric = sampleMs;
		return;
	}

	*metric = ((*metric) * 0.90) + (sampleMs * 0.10);
}

static void UpdateNativeTimingMetrics(MetalContext *context, uint64_t totalFrameNanos,
	uint64_t sceneNanos, uint64_t uiUploadNanos, uint64_t uiDrawNanos)
{
	if (context == nullptr)
	{
		return;
	}

	UpdateSmoothedMetric(&context->nativeFrameMs, totalFrameNanos);
	UpdateSmoothedMetric(&context->nativeSceneMs, sceneNanos);
	UpdateSmoothedMetric(&context->nativeUiUploadMs, uiUploadNanos);
	UpdateSmoothedMetric(&context->nativeUiDrawMs, uiDrawNanos);
}

static void NormalizeLayerVisibilityAndGeometry(MetalContext *context, bool *outVisibilityRepaired)
{
	CALayer *frameLayer = (context != nullptr && context->hostLayer != nil)
		? context->hostLayer
		: (context != nullptr ? (CALayer *) context->layer : nil);
	if (context == nullptr || context->layer == nil || frameLayer == nil)
	{
		return;
	}

	if (outVisibilityRepaired != nullptr)
	{
		*outVisibilityRepaired = false;
	}

	int widthPixels = context->widthPixels;
	int heightPixels = context->heightPixels;
	float scaleX = context->scaleX;
	float scaleY = context->scaleY;

	if (widthPixels < 1)
	{
		widthPixels = 1;
	}
	if (heightPixels < 1)
	{
		heightPixels = 1;
	}
	if (scaleX <= 0.f)
	{
		scaleX = 1.f;
	}
	if (scaleY <= 0.f)
	{
		scaleY = 1.f;
	}

	const CGFloat widthPoints = (CGFloat) widthPixels / (CGFloat) scaleX;
	const CGFloat heightPoints = (CGFloat) heightPixels / (CGFloat) scaleY;
	const CGFloat contentsScale = (CGFloat) ((scaleX > scaleY) ? scaleX : scaleY);
	const CGSize drawableSize = CGSizeMake((CGFloat) widthPixels, (CGFloat) heightPixels);

	RunOnMainThreadSync(^
	{
		bool repaired = false;

		if (frameLayer.hidden)
		{
			frameLayer.hidden = NO;
			repaired = true;
		}
		if (frameLayer.opacity < 0.999f)
		{
			frameLayer.opacity = 1.0f;
			repaired = true;
		}
		if (frameLayer.zPosition < 1024.0f)
		{
			frameLayer.zPosition = 1024.0f;
			repaired = true;
		}

		frameLayer.contentsGravity = kCAGravityResize;

		if (context->hostLayer != nil && context->layer.superlayer != context->hostLayer)
		{
			[context->layer removeFromSuperlayer];
			[context->hostLayer addSublayer:context->layer];
			repaired = true;
		}

		context->layer.hidden = NO;
		context->layer.opacity = 1.0f;
			context->layer.contentsGravity = kCAGravityResize;
			context->layer.contentsScale = contentsScale;
			context->layer.drawableSize = drawableSize;
			frameLayer.contentsScale = contentsScale;

			if (context->hostLayer != nil)
			{
				CGRect hostBounds = context->hostLayer.bounds;
				if (!CGRectEqualToRect(context->layer.frame, hostBounds))
				{
					context->layer.frame = hostBounds;
					repaired = true;
				}
				if (!CGRectEqualToRect(context->layer.bounds, hostBounds))
				{
					context->layer.bounds = hostBounds;
					repaired = true;
				}
			}

			if (outVisibilityRepaired != nullptr)
			{
			*outVisibilityRepaired = repaired;
		}
	});
}

static void EnsureLayerAttachment(JNIEnv *env, MetalContext *context, bool forceAttach)
{
	CALayer *attachmentLayer = (context != nullptr && context->hostLayer != nil)
		? context->hostLayer
		: (context != nullptr ? (CALayer *) context->layer : nil);
	if (env == nullptr || context == nullptr || context->layer == nil || attachmentLayer == nil
		|| context->canvasGlobalRef == nullptr)
	{
		return;
	}

	++context->layerRepairChecks;

	bool visibilityRepaired = false;
	NormalizeLayerVisibilityAndGeometry(context, &visibilityRepaired);
	if (visibilityRepaired)
	{
		++context->layerVisibilityRepairs;
		LogThrottled("INFO", "metalgpu.layer.visibility_repair",
			"Layer visibility/geometry normalized (checks=%llu repairs=%llu)",
			(unsigned long long) context->layerRepairChecks,
			(unsigned long long) context->layerVisibilityRepairs);
	}

	__block bool detached = false;
	RunOnMainThreadSync(^
	{
		detached = (attachmentLayer.superlayer == nil);
	});

	if (!forceAttach && !detached)
	{
		return;
	}

	++context->layerRepairAttempts;
	const bool attached = AttachLayerToCanvas(env, context, context->canvasGlobalRef, attachmentLayer);
	if (attached)
	{
		++context->layerRepairSuccesses;
		NormalizeLayerVisibilityAndGeometry(context, nullptr);
		LogThrottled("INFO", "metalgpu.layer.reattach.success",
			"Layer attach repair succeeded (detached=%d attempts=%llu success=%llu)",
			detached ? 1 : 0,
			(unsigned long long) context->layerRepairAttempts,
			(unsigned long long) context->layerRepairSuccesses);
	}
	else
	{
		LogThrottled("WARN", "metalgpu.layer.reattach.failed",
			"Layer attach repair failed (detached=%d attempts=%llu success=%llu)",
			detached ? 1 : 0,
			(unsigned long long) context->layerRepairAttempts,
			(unsigned long long) context->layerRepairSuccesses);
	}
}

static void ApplyLayerGeometry(MetalContext *context, int widthPixels, int heightPixels, float scaleX, float scaleY)
{
	if (context == nullptr || context->layer == nil)
	{
		return;
	}

	if (widthPixels < 1)
	{
		widthPixels = 1;
	}
	if (heightPixels < 1)
	{
		heightPixels = 1;
	}
	if (scaleX <= 0.f)
	{
		scaleX = 1.f;
	}
	if (scaleY <= 0.f)
	{
		scaleY = 1.f;
	}

	context->widthPixels = widthPixels;
	context->heightPixels = heightPixels;
	context->scaleX = scaleX;
	context->scaleY = scaleY;

	NormalizeLayerVisibilityAndGeometry(context, nullptr);
}

static void ApplyLayerFrameFromSurfaceInfo(MetalContext *context, JAWT_DrawingSurfaceInfo *dsi,
	id<JAWT_SurfaceLayers> surfaceLayers)
{
	CALayer *frameLayer = (context != nullptr && context->hostLayer != nil)
		? context->hostLayer
		: (context != nullptr ? (CALayer *) context->layer : nil);
	if (context == nullptr || context->layer == nil || frameLayer == nil || dsi == nullptr || surfaceLayers == nil)
	{
		return;
	}

	const int boundsX = dsi->bounds.x;
	const int boundsY = dsi->bounds.y;
	const int boundsWidth = (dsi->bounds.width > 0) ? dsi->bounds.width : 1;
	const int boundsHeight = (dsi->bounds.height > 0) ? dsi->bounds.height : 1;
	const int insetOffsetX = context->insetOffsetX;
	const int insetOffsetY = context->insetOffsetY;
	const bool manualFrameGeometry = IsManualFrameGeometryEnabled();
	const bool forceFrontmostLayer = IsForceFrontmostLayerEnabled();
	__block bool windowLayerFallbackReparented = false;
	__block bool frontmostReordered = false;
	const bool useWindowLayerFallback = IsWindowLayerFallbackEnabled();
	__block bool frameLayerHasSuperlayer = false;
	__block bool frameLayerAttachedToWindowLayer = false;
	__block bool frameLayerHidden = false;
	__block float frameLayerOpacity = 0.0f;
	__block CGRect frameLayerFrame = CGRectZero;
	__block CGRect frameLayerBounds = CGRectZero;

	__block CGRect resolvedFrame = CGRectMake((CGFloat) boundsX, (CGFloat) boundsY, (CGFloat) boundsWidth, (CGFloat) boundsHeight);
	__block CGSize windowSize = CGSizeZero;

	RunOnMainThreadSync(^
		{
			[CATransaction begin];
			[CATransaction setDisableActions:YES];

			if (context->hostLayer != nil && context->layer.superlayer != context->hostLayer)
			{
				[context->layer removeFromSuperlayer];
				[context->hostLayer addSublayer:context->layer];
		}

		CALayer *windowLayer = surfaceLayers.windowLayer;
			if (windowLayer != nil)
			{
				CGRect windowBounds = windowLayer.bounds;
				windowSize = windowBounds.size;
				const CGFloat x = (CGFloat) boundsX + (CGFloat) insetOffsetX;
				const CGFloat yTopLeft = (CGFloat) boundsY + (CGFloat) insetOffsetY;
				const CGFloat y = windowBounds.size.height - yTopLeft - (CGFloat) boundsHeight;
				resolvedFrame = CGRectMake(x, y, (CGFloat) boundsWidth, (CGFloat) boundsHeight);

				if (useWindowLayerFallback && frameLayer.superlayer != windowLayer)
				{
					[frameLayer removeFromSuperlayer];
					[windowLayer addSublayer:frameLayer];
					windowLayerFallbackReparented = true;
				}

				if (forceFrontmostLayer && frameLayer.superlayer == windowLayer)
				{
					[frameLayer removeFromSuperlayer];
					[windowLayer addSublayer:frameLayer];
					frontmostReordered = true;
				}
			}

			const bool needsBootstrapFrame =
				(frameLayer.frame.size.width < 1.0 || frameLayer.frame.size.height < 1.0 ||
				 frameLayer.bounds.size.width < 1.0 || frameLayer.bounds.size.height < 1.0);
			const bool shouldApplyManualFrame = manualFrameGeometry || needsBootstrapFrame;
			if (shouldApplyManualFrame)
			{
				frameLayer.frame = resolvedFrame;
				frameLayer.bounds = CGRectMake(0, 0, resolvedFrame.size.width, resolvedFrame.size.height);
				if (context->hostLayer != nil)
				{
					context->layer.frame = context->hostLayer.bounds;
					context->layer.bounds = context->hostLayer.bounds;
				}
			}
			else if (context->hostLayer != nil)
			{
				context->layer.frame = context->hostLayer.bounds;
				context->layer.bounds = context->hostLayer.bounds;
			}

			CALayer *superLayer = frameLayer.superlayer;
			frameLayerHasSuperlayer = (superLayer != nil);
			frameLayerAttachedToWindowLayer = (windowLayer != nil && superLayer == windowLayer);
			frameLayerHidden = frameLayer.hidden;
			frameLayerOpacity = frameLayer.opacity;
			frameLayerFrame = frameLayer.frame;
			frameLayerBounds = frameLayer.bounds;

			[CATransaction commit];
			[CATransaction flush];
		});

	LogLine("INFO",
		"Attach frame bounds=(%d,%d %dx%d) insets=(%d,%d) window=(%.1f,%.1f) resolved=(%.1f,%.1f %.1fx%.1f) "
		"layerFrame=(%.1f,%.1f %.1fx%.1f) layerBounds=(%.1f,%.1f %.1fx%.1f) manualFrame=%d forceFront=%d fallback=%d reparents=%d frontReorder=%d "
		"super=%d winAttach=%d hidden=%d opacity=%.2f",
		boundsX, boundsY, boundsWidth, boundsHeight,
		insetOffsetX, insetOffsetY,
		windowSize.width, windowSize.height,
		resolvedFrame.origin.x, resolvedFrame.origin.y, resolvedFrame.size.width, resolvedFrame.size.height,
		frameLayerFrame.origin.x, frameLayerFrame.origin.y, frameLayerFrame.size.width, frameLayerFrame.size.height,
		frameLayerBounds.origin.x, frameLayerBounds.origin.y, frameLayerBounds.size.width, frameLayerBounds.size.height,
		manualFrameGeometry ? 1 : 0,
		forceFrontmostLayer ? 1 : 0,
		useWindowLayerFallback ? 1 : 0,
		windowLayerFallbackReparented ? 1 : 0,
		frontmostReordered ? 1 : 0,
		frameLayerHasSuperlayer ? 1 : 0,
		frameLayerAttachedToWindowLayer ? 1 : 0,
		frameLayerHidden ? 1 : 0,
		frameLayerOpacity);
}

static bool AttachLayerToCanvas(JNIEnv *env, MetalContext *context, jobject canvas, CALayer *layer)
{
	if (env == nullptr || canvas == nullptr || layer == nil)
	{
		LogLine("ERROR", "AttachLayerToCanvas called with invalid args");
		return false;
	}

	jclass canvasClass = env->GetObjectClass(canvas);
	if (canvasClass == nullptr)
	{
		LogLine("ERROR", "AttachLayerToCanvas could not resolve Canvas class");
		return false;
	}

	jmethodID isDisplayableMethod = env->GetMethodID(canvasClass, "isDisplayable", "()Z");
	jmethodID isShowingMethod = env->GetMethodID(canvasClass, "isShowing", "()Z");
	jmethodID getWidthMethod = env->GetMethodID(canvasClass, "getWidth", "()I");
	jmethodID getHeightMethod = env->GetMethodID(canvasClass, "getHeight", "()I");
	if (isDisplayableMethod == nullptr || isShowingMethod == nullptr || getWidthMethod == nullptr || getHeightMethod == nullptr)
	{
		env->DeleteLocalRef(canvasClass);
		LogLine("ERROR", "AttachLayerToCanvas failed to resolve Canvas readiness methods");
		return false;
	}

	jboolean displayable = env->CallBooleanMethod(canvas, isDisplayableMethod);
	jboolean showing = env->CallBooleanMethod(canvas, isShowingMethod);
	jint canvasWidth = env->CallIntMethod(canvas, getWidthMethod);
	jint canvasHeight = env->CallIntMethod(canvas, getHeightMethod);
	env->DeleteLocalRef(canvasClass);

	if (env->ExceptionCheck())
	{
		env->ExceptionClear();
		LogLine("ERROR", "AttachLayerToCanvas failed to query Canvas state");
		return false;
	}

	if (displayable != JNI_TRUE || showing != JNI_TRUE || canvasWidth <= 0 || canvasHeight <= 0)
	{
		LogThrottled("WARN", "metalgpu.attach.canvas_not_ready",
			"AttachLayerToCanvas deferred: displayable=%d showing=%d width=%d height=%d",
			displayable == JNI_TRUE ? 1 : 0,
			showing == JNI_TRUE ? 1 : 0,
			(int) canvasWidth,
			(int) canvasHeight);
		return false;
	}

	JAWT awt{};
	awt.version = JAWT_VERSION_1_7;
	if (JAWT_GetAWT(env, &awt) == JNI_FALSE)
	{
		LogLine("ERROR", "JAWT_GetAWT failed");
		return false;
	}

	bool awtLocked = false;
	if (awt.Lock != nullptr && awt.Unlock != nullptr)
	{
		awt.Lock(env);
		awtLocked = true;
	}

	JAWT_DrawingSurface *ds = awt.GetDrawingSurface(env, canvas);
	if (ds == nullptr)
	{
		LogLine("ERROR", "GetDrawingSurface returned null");
		if (awtLocked)
		{
			awt.Unlock(env);
		}
		return false;
	}

	bool locked = false;
	bool success = false;
	JAWT_DrawingSurfaceInfo *dsi = nullptr;

	do
	{
		jint lock = ds->Lock(ds);
		if ((lock & JAWT_LOCK_ERROR) != 0)
		{
			LogLine("ERROR", "Drawing surface lock failed");
			break;
		}
		locked = true;

		dsi = ds->GetDrawingSurfaceInfo(ds);
		if (dsi == nullptr)
		{
			LogLine("ERROR", "GetDrawingSurfaceInfo returned null");
			break;
		}

		id<JAWT_SurfaceLayers> surfaceLayers = (id<JAWT_SurfaceLayers>) dsi->platformInfo;
		if (surfaceLayers == nil)
		{
			LogLine("ERROR", "JAWT platformInfo did not provide SurfaceLayers");
			break;
		}

		RunOnMainThreadSync(^
		{
			surfaceLayers.layer = layer;
			if (context != nullptr && context->hostLayer != nil && context->layer != nil
				&& context->layer.superlayer != context->hostLayer)
			{
				[context->layer removeFromSuperlayer];
				[context->hostLayer addSublayer:context->layer];
			}
		});
		ApplyLayerFrameFromSurfaceInfo(context, dsi, surfaceLayers);

		success = true;
	}
	while (false);

	if (dsi != nullptr)
	{
		ds->FreeDrawingSurfaceInfo(dsi);
	}
	if (locked)
	{
		ds->Unlock(ds);
	}
	awt.FreeDrawingSurface(ds);
	if (awtLocked)
	{
		awt.Unlock(env);
	}

	if (success)
	{
		LogLine("INFO", "Attached surface layer via JAWT SurfaceLayers");
	}

	return success;
}

static bool UpdateLayerFrameFromCanvas(JNIEnv *env, MetalContext *context, jobject canvas)
{
	if (env == nullptr || context == nullptr || canvas == nullptr || context->layer == nil)
	{
		return false;
	}

	JAWT awt{};
	awt.version = JAWT_VERSION_1_7;
	if (JAWT_GetAWT(env, &awt) == JNI_FALSE)
	{
		return false;
	}

	bool awtLocked = false;
	if (awt.Lock != nullptr && awt.Unlock != nullptr)
	{
		awt.Lock(env);
		awtLocked = true;
	}

	JAWT_DrawingSurface *ds = awt.GetDrawingSurface(env, canvas);
	if (ds == nullptr)
	{
		if (awtLocked)
		{
			awt.Unlock(env);
		}
		return false;
	}

	bool locked = false;
	bool success = false;
	JAWT_DrawingSurfaceInfo *dsi = nullptr;

	do
	{
		jint lock = ds->Lock(ds);
		if ((lock & JAWT_LOCK_ERROR) != 0)
		{
			break;
		}
		locked = true;

		dsi = ds->GetDrawingSurfaceInfo(ds);
		if (dsi == nullptr)
		{
			break;
		}

		id<JAWT_SurfaceLayers> surfaceLayers = (id<JAWT_SurfaceLayers>) dsi->platformInfo;
		if (surfaceLayers == nil)
		{
			break;
		}

		ApplyLayerFrameFromSurfaceInfo(context, dsi, surfaceLayers);
		success = true;
	}
	while (false);

	if (dsi != nullptr)
	{
		ds->FreeDrawingSurfaceInfo(dsi);
	}
	if (locked)
	{
		ds->Unlock(ds);
	}
	awt.FreeDrawingSurface(ds);
	if (awtLocked)
	{
		awt.Unlock(env);
	}

	return success;
}

static void DetachLayerFromCanvas(JNIEnv *env, jobject canvas, CALayer *layer)
{
	if (env == nullptr || canvas == nullptr)
	{
		return;
	}

	// During window/plugin teardown the AWT canvas can already be undisplayable.
	// Avoid JAWT surface access in that state; it can SIGSEGV on macOS.
	jclass canvasClass = env->GetObjectClass(canvas);
	if (canvasClass == nullptr)
	{
		return;
	}
	jmethodID isDisplayableMethod = env->GetMethodID(canvasClass, "isDisplayable", "()Z");
	jmethodID isShowingMethod = env->GetMethodID(canvasClass, "isShowing", "()Z");
	jmethodID getWidthMethod = env->GetMethodID(canvasClass, "getWidth", "()I");
	jmethodID getHeightMethod = env->GetMethodID(canvasClass, "getHeight", "()I");
	if (isDisplayableMethod == nullptr || isShowingMethod == nullptr || getWidthMethod == nullptr || getHeightMethod == nullptr)
	{
		env->DeleteLocalRef(canvasClass);
		if (env->ExceptionCheck())
		{
			env->ExceptionClear();
		}
		return;
	}

	jboolean displayable = env->CallBooleanMethod(canvas, isDisplayableMethod);
	jboolean showing = env->CallBooleanMethod(canvas, isShowingMethod);
	jint canvasWidth = env->CallIntMethod(canvas, getWidthMethod);
	jint canvasHeight = env->CallIntMethod(canvas, getHeightMethod);
	env->DeleteLocalRef(canvasClass);
	if (env->ExceptionCheck())
	{
		env->ExceptionClear();
		return;
	}
	if (displayable != JNI_TRUE || showing != JNI_TRUE || canvasWidth <= 0 || canvasHeight <= 0)
	{
		return;
	}

	JAWT awt{};
	awt.version = JAWT_VERSION_1_7;
	if (JAWT_GetAWT(env, &awt) == JNI_FALSE)
	{
		return;
	}

	bool awtLocked = false;
	if (awt.Lock != nullptr && awt.Unlock != nullptr)
	{
		awt.Lock(env);
		awtLocked = true;
	}

	JAWT_DrawingSurface *ds = awt.GetDrawingSurface(env, canvas);
	if (ds == nullptr)
	{
		if (awtLocked)
		{
			awt.Unlock(env);
		}
		return;
	}

	bool locked = false;
	JAWT_DrawingSurfaceInfo *dsi = nullptr;

	do
	{
		jint lock = ds->Lock(ds);
		if ((lock & JAWT_LOCK_ERROR) != 0)
		{
			break;
		}
		locked = true;

		dsi = ds->GetDrawingSurfaceInfo(ds);
		if (dsi == nullptr)
		{
			break;
		}

		id<JAWT_SurfaceLayers> surfaceLayers = (id<JAWT_SurfaceLayers>) dsi->platformInfo;
		if (surfaceLayers == nil)
		{
			break;
		}

		RunOnMainThreadSync(^
		{
			if (layer == nil || surfaceLayers.layer == layer)
			{
				surfaceLayers.layer = nil;
			}
		});
	}
	while (false);

	if (dsi != nullptr)
	{
		ds->FreeDrawingSurfaceInfo(dsi);
	}
	if (locked)
	{
		ds->Unlock(ds);
	}
	awt.FreeDrawingSurface(ds);
	if (awtLocked)
	{
		awt.Unlock(env);
	}
}

static void OverlayColorToFloat4(jint overlayColor, float *outRgba)
{
	uint32_t color = (uint32_t) overlayColor;
	const float inv255 = 1.0f / 255.0f;
	outRgba[0] = ((color >> 16) & 0xFFu) * inv255;
	outRgba[1] = ((color >> 8) & 0xFFu) * inv255;
	outRgba[2] = (color & 0xFFu) * inv255;
	outRgba[3] = ((color >> 24) & 0xFFu) * inv255;
}

static MTLClearColor OverlayColorToClearColor(jint overlayColor)
{
	uint32_t color = (uint32_t) overlayColor;
	const double inv255 = 1.0 / 255.0;
	return MTLClearColorMake(
		((color >> 16) & 0xFFu) * inv255,
		((color >> 8) & 0xFFu) * inv255,
		(color & 0xFFu) * inv255,
		((color >> 24) & 0xFFu) * inv255);
}

static bool IsLiveContext(jlong backendHandle, MetalContext **outContext)
{
	if (backendHandle == 0 || outContext == nullptr)
	{
		return false;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> lock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end())
	{
		return false;
	}

	*outContext = context;
	return true;
}

static bool EnsureUiSamplerState(MetalContext *context)
{
	if (context->uiSamplerState != nil)
	{
		return true;
	}

	MTLSamplerDescriptor *samplerDescriptor = [[MTLSamplerDescriptor alloc] init];
	samplerDescriptor.minFilter = MTLSamplerMinMagFilterLinear;
	samplerDescriptor.magFilter = MTLSamplerMinMagFilterLinear;
	samplerDescriptor.sAddressMode = MTLSamplerAddressModeClampToEdge;
	samplerDescriptor.tAddressMode = MTLSamplerAddressModeClampToEdge;
	id<MTLSamplerState> samplerState = [context->device newSamplerStateWithDescriptor:samplerDescriptor];
	[samplerDescriptor release];

	if (samplerState == nil)
	{
		LogOnce("WARN", &context->uiSamplerFailureLogged, "Failed to create UI sampler state");
		return false;
	}

	context->uiSamplerState = samplerState;
	return true;
}

static bool EnsureUiPipeline(MetalContext *context)
{
	if (context->uiPipelineState != nil)
	{
		return true;
	}

	if (context->uiLibrary == nil)
	{
		NSString *source = [NSString stringWithUTF8String:kUiShaderSource];
		NSError *error = nil;
		id<MTLLibrary> library = [context->device newLibraryWithSource:source options:nil error:&error];
		if (library == nil)
		{
			NSString *reason = (error != nil && error.localizedDescription != nil) ? error.localizedDescription : @"unknown";
			LogOnce("WARN", &context->uiPipelineFailureLogged, "Failed to compile UI pipeline library: %s",
				[reason UTF8String]);
			return false;
		}
		context->uiLibrary = library;
	}

	id<MTLFunction> vertexFunction = [context->uiLibrary newFunctionWithName:@"uiFullscreenVertex"];
	if (vertexFunction == nil)
	{
		LogOnce("WARN", &context->uiPipelineFailureLogged, "Failed to resolve UI vertex function");
		return false;
	}

	id<MTLFunction> fragmentFunction = [context->uiLibrary newFunctionWithName:@"uiFullscreenFragment"];
	if (fragmentFunction == nil)
	{
		[vertexFunction release];
		LogOnce("WARN", &context->uiPipelineFailureLogged, "Failed to resolve UI fragment function");
		return false;
	}

	MTLRenderPipelineDescriptor *pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
	pipelineDescriptor.label = @"MetalGpu UI blit";
	pipelineDescriptor.vertexFunction = vertexFunction;
	pipelineDescriptor.fragmentFunction = fragmentFunction;
	pipelineDescriptor.colorAttachments[0].pixelFormat = MTLPixelFormatBGRA8Unorm;
	pipelineDescriptor.colorAttachments[0].blendingEnabled = YES;
	pipelineDescriptor.colorAttachments[0].rgbBlendOperation = MTLBlendOperationAdd;
	pipelineDescriptor.colorAttachments[0].alphaBlendOperation = MTLBlendOperationAdd;
	pipelineDescriptor.colorAttachments[0].sourceRGBBlendFactor = MTLBlendFactorSourceAlpha;
	pipelineDescriptor.colorAttachments[0].sourceAlphaBlendFactor = MTLBlendFactorSourceAlpha;
	pipelineDescriptor.colorAttachments[0].destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
	pipelineDescriptor.colorAttachments[0].destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
	LogThrottled("INFO", "metalgpu.ui.blend_mode", "UI blend mode configured: srcRGB=SourceAlpha dstRGB=OneMinusSourceAlpha srcA=SourceAlpha dstA=OneMinusSourceAlpha");

	NSError *pipelineError = nil;
	id<MTLRenderPipelineState> pipelineState = [context->device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&pipelineError];
	[pipelineDescriptor release];
	[vertexFunction release];
	[fragmentFunction release];

	if (pipelineState == nil)
	{
		NSString *reason = (pipelineError != nil && pipelineError.localizedDescription != nil)
			? pipelineError.localizedDescription : @"unknown";
		LogOnce("WARN", &context->uiPipelineFailureLogged, "Failed to create UI pipeline state: %s", [reason UTF8String]);
		return false;
	}

	context->uiPipelineState = pipelineState;
	return true;
}

static bool EnsureSceneTestTrianglePipeline(MetalContext *context)
{
	if (context->sceneTrianglePipelineState != nil)
	{
		return true;
	}

	if (context->sceneTriangleLibrary == nil)
	{
		NSString *source = [NSString stringWithUTF8String:kSceneTestTriangleShaderSource];
		NSError *error = nil;
		id<MTLLibrary> library = [context->device newLibraryWithSource:source options:nil error:&error];
		if (library == nil)
		{
			NSString *reason = (error != nil && error.localizedDescription != nil) ? error.localizedDescription : @"unknown";
			LogOnce("WARN", &context->sceneTrianglePipelineFailureLogged, "Failed to compile scene test triangle library: %s",
				[reason UTF8String]);
			return false;
		}
		context->sceneTriangleLibrary = library;
	}

	id<MTLFunction> vertexFunction = [context->sceneTriangleLibrary newFunctionWithName:@"sceneTestTriangleVertex"];
	if (vertexFunction == nil)
	{
		LogOnce("WARN", &context->sceneTrianglePipelineFailureLogged, "Failed to resolve scene test triangle vertex function");
		return false;
	}

	id<MTLFunction> fragmentFunction = [context->sceneTriangleLibrary newFunctionWithName:@"sceneTestTriangleFragment"];
	if (fragmentFunction == nil)
	{
		[vertexFunction release];
		LogOnce("WARN", &context->sceneTrianglePipelineFailureLogged, "Failed to resolve scene test triangle fragment function");
		return false;
	}

	MTLRenderPipelineDescriptor *pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
	pipelineDescriptor.label = @"MetalGpu Scene Test Triangle";
	pipelineDescriptor.vertexFunction = vertexFunction;
	pipelineDescriptor.fragmentFunction = fragmentFunction;
	pipelineDescriptor.colorAttachments[0].pixelFormat = MTLPixelFormatBGRA8Unorm;

	NSError *pipelineError = nil;
	id<MTLRenderPipelineState> pipelineState = [context->device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&pipelineError];
	[pipelineDescriptor release];
	[vertexFunction release];
	[fragmentFunction release];

	if (pipelineState == nil)
	{
		NSString *reason = (pipelineError != nil && pipelineError.localizedDescription != nil) ? pipelineError.localizedDescription : @"unknown";
		LogOnce("WARN", &context->sceneTrianglePipelineFailureLogged,
			"Failed to create scene test triangle pipeline state: %s", [reason UTF8String]);
		return false;
	}

	context->sceneTrianglePipelineState = pipelineState;
	return true;
}

static bool EnsureSceneTerrainPipeline(MetalContext *context)
{
	if (context->sceneTerrainPipelineState != nil)
	{
		return true;
	}

	if (context->sceneTerrainLibrary == nil)
	{
		NSString *source = [NSString stringWithUTF8String:kSceneTerrainShaderSource];
		NSError *error = nil;
		id<MTLLibrary> library = [context->device newLibraryWithSource:source options:nil error:&error];
		if (library == nil)
		{
			NSString *reason = (error != nil && error.localizedDescription != nil) ? error.localizedDescription : @"unknown";
			LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged,
				"Failed to compile scene terrain library: %s", [reason UTF8String]);
			return false;
		}
		context->sceneTerrainLibrary = library;
	}

	id<MTLFunction> vertexFunction = [context->sceneTerrainLibrary newFunctionWithName:@"sceneTerrainVertex"];
	if (vertexFunction == nil)
	{
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged, "Failed to resolve scene terrain vertex function");
		return false;
	}

	id<MTLFunction> fragmentFunction = [context->sceneTerrainLibrary newFunctionWithName:@"sceneTerrainFragment"];
	if (fragmentFunction == nil)
	{
		[vertexFunction release];
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged, "Failed to resolve scene terrain fragment function");
		return false;
	}

	MTLVertexDescriptor *vertexDescriptor = [[MTLVertexDescriptor alloc] init];
	vertexDescriptor.attributes[0].format = MTLVertexFormatFloat3;
	vertexDescriptor.attributes[0].offset = 0;
	vertexDescriptor.attributes[0].bufferIndex = 0;
	vertexDescriptor.attributes[1].format = MTLVertexFormatFloat2;
	vertexDescriptor.attributes[1].offset = sizeof(float) * 3;
	vertexDescriptor.attributes[1].bufferIndex = 0;
	vertexDescriptor.attributes[2].format = MTLVertexFormatFloat;
	vertexDescriptor.attributes[2].offset = sizeof(float) * 5;
	vertexDescriptor.attributes[2].bufferIndex = 0;
	vertexDescriptor.attributes[3].format = MTLVertexFormatFloat;
	vertexDescriptor.attributes[3].offset = sizeof(float) * 6;
	vertexDescriptor.attributes[3].bufferIndex = 0;
	vertexDescriptor.attributes[4].format = MTLVertexFormatFloat4;
	vertexDescriptor.attributes[4].offset = sizeof(float) * 7;
	vertexDescriptor.attributes[4].bufferIndex = 0;
	vertexDescriptor.layouts[0].stride = sizeof(float) * kSceneTerrainVertexFloats;
	vertexDescriptor.layouts[0].stepFunction = MTLVertexStepFunctionPerVertex;
	vertexDescriptor.layouts[0].stepRate = 1;

	MTLRenderPipelineDescriptor *pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
	pipelineDescriptor.label = @"MetalGpu Scene Terrain";
	pipelineDescriptor.vertexFunction = vertexFunction;
	pipelineDescriptor.fragmentFunction = fragmentFunction;
	pipelineDescriptor.vertexDescriptor = vertexDescriptor;
	pipelineDescriptor.colorAttachments[0].pixelFormat = MTLPixelFormatBGRA8Unorm;
	pipelineDescriptor.colorAttachments[0].blendingEnabled = YES;
	pipelineDescriptor.colorAttachments[0].rgbBlendOperation = MTLBlendOperationAdd;
	pipelineDescriptor.colorAttachments[0].alphaBlendOperation = MTLBlendOperationAdd;
	pipelineDescriptor.colorAttachments[0].sourceRGBBlendFactor = MTLBlendFactorSourceAlpha;
	pipelineDescriptor.colorAttachments[0].destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
	pipelineDescriptor.colorAttachments[0].sourceAlphaBlendFactor = MTLBlendFactorOne;
	pipelineDescriptor.colorAttachments[0].destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
	pipelineDescriptor.depthAttachmentPixelFormat = MTLPixelFormatDepth32Float;

	NSError *pipelineError = nil;
	id<MTLRenderPipelineState> pipelineState =
		[context->device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&pipelineError];
	[pipelineDescriptor release];
	[vertexDescriptor release];
	[vertexFunction release];
	[fragmentFunction release];

	if (pipelineState == nil)
	{
		NSString *reason = (pipelineError != nil && pipelineError.localizedDescription != nil)
			? pipelineError.localizedDescription : @"unknown";
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged,
			"Failed to create scene terrain pipeline state: %s", [reason UTF8String]);
		return false;
	}

	context->sceneTerrainPipelineState = pipelineState;
	return true;
}

static bool EnsureSceneTerrainDepthWritePipeline(MetalContext *context)
{
	if (context->sceneTerrainDepthWritePipelineState != nil)
	{
		return true;
	}

	if (context->sceneTerrainLibrary == nil)
	{
		NSString *source = [NSString stringWithUTF8String:kSceneTerrainShaderSource];
		NSError *error = nil;
		id<MTLLibrary> library = [context->device newLibraryWithSource:source options:nil error:&error];
		if (library == nil)
		{
			NSString *reason = (error != nil && error.localizedDescription != nil) ? error.localizedDescription : @"unknown";
			LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged,
				"Failed to compile scene terrain library: %s", [reason UTF8String]);
			return false;
		}
		context->sceneTerrainLibrary = library;
	}

	id<MTLFunction> vertexFunction = [context->sceneTerrainLibrary newFunctionWithName:@"sceneTerrainVertex"];
	if (vertexFunction == nil)
	{
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged, "Failed to resolve scene terrain vertex function");
		return false;
	}

	id<MTLFunction> fragmentFunction = [context->sceneTerrainLibrary newFunctionWithName:@"sceneTerrainFragment"];
	if (fragmentFunction == nil)
	{
		[vertexFunction release];
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged, "Failed to resolve scene terrain fragment function");
		return false;
	}

	MTLVertexDescriptor *vertexDescriptor = [[MTLVertexDescriptor alloc] init];
	vertexDescriptor.attributes[0].format = MTLVertexFormatFloat3;
	vertexDescriptor.attributes[0].offset = 0;
	vertexDescriptor.attributes[0].bufferIndex = 0;
	vertexDescriptor.attributes[1].format = MTLVertexFormatFloat2;
	vertexDescriptor.attributes[1].offset = sizeof(float) * 3;
	vertexDescriptor.attributes[1].bufferIndex = 0;
	vertexDescriptor.attributes[2].format = MTLVertexFormatFloat;
	vertexDescriptor.attributes[2].offset = sizeof(float) * 5;
	vertexDescriptor.attributes[2].bufferIndex = 0;
	vertexDescriptor.attributes[3].format = MTLVertexFormatFloat;
	vertexDescriptor.attributes[3].offset = sizeof(float) * 6;
	vertexDescriptor.attributes[3].bufferIndex = 0;
	vertexDescriptor.attributes[4].format = MTLVertexFormatFloat4;
	vertexDescriptor.attributes[4].offset = sizeof(float) * 7;
	vertexDescriptor.attributes[4].bufferIndex = 0;
	vertexDescriptor.layouts[0].stride = sizeof(float) * kSceneTerrainVertexFloats;
	vertexDescriptor.layouts[0].stepFunction = MTLVertexStepFunctionPerVertex;
	vertexDescriptor.layouts[0].stepRate = 1;

	MTLRenderPipelineDescriptor *pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
	pipelineDescriptor.label = @"MetalGpu Scene Terrain (Depth Writeback)";
	pipelineDescriptor.vertexFunction = vertexFunction;
	pipelineDescriptor.fragmentFunction = fragmentFunction;
	pipelineDescriptor.vertexDescriptor = vertexDescriptor;
	pipelineDescriptor.colorAttachments[0].pixelFormat = MTLPixelFormatBGRA8Unorm;
	pipelineDescriptor.colorAttachments[0].writeMask = MTLColorWriteMaskNone;
	pipelineDescriptor.colorAttachments[0].blendingEnabled = NO;
	pipelineDescriptor.depthAttachmentPixelFormat = MTLPixelFormatDepth32Float;

	NSError *pipelineError = nil;
	id<MTLRenderPipelineState> pipelineState =
		[context->device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&pipelineError];
	[pipelineDescriptor release];
	[vertexDescriptor release];
	[vertexFunction release];
	[fragmentFunction release];

	if (pipelineState == nil)
	{
		NSString *reason = (pipelineError != nil && pipelineError.localizedDescription != nil)
			? pipelineError.localizedDescription : @"unknown";
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged,
			"Failed to create scene terrain depth-write pipeline state: %s", [reason UTF8String]);
		return false;
	}

	context->sceneTerrainDepthWritePipelineState = pipelineState;
	return true;
}

static bool SupportsHardwareRayTracing(MetalContext *context)
{
	if (context == nullptr || context->device == nil)
	{
		return false;
	}

	if (context->sceneRayTracingSupportChecked)
	{
		return context->sceneRayTracingSupported;
	}

	BOOL supportsComputeRayTracing = [context->device supportsRaytracing];
	BOOL supportsRenderRayTracing = NO;
	if (@available(macOS 12.0, *))
	{
		supportsRenderRayTracing = [context->device supportsRaytracingFromRender];
	}
	context->sceneRayTracingSupported = (supportsComputeRayTracing == YES && supportsRenderRayTracing == YES);
	context->sceneRayTracingSupportChecked = true;

	if (context->sceneRayTracingSupported)
	{
		if (!context->sceneRayTracingSupportLogged)
		{
			context->sceneRayTracingSupportLogged = true;
			LogLine("INFO", "Hardware ray tracing supported by current Metal device");
		}
	}
	else if (!context->sceneRayTracingUnsupportedLogged)
	{
		context->sceneRayTracingUnsupportedLogged = true;
		LogLine("WARN", "Hardware ray tracing requested but this Metal device does not support render-stage RT");
	}

	return context->sceneRayTracingSupported;
}

static bool EnsureSceneHardwareRayTracingPipeline(MetalContext *context)
{
	if (context == nullptr || context->device == nil)
	{
		return false;
	}

	if (!SupportsHardwareRayTracing(context))
	{
		return false;
	}

	if (context->sceneRayTracingPipelineState != nil)
	{
		return true;
	}

	// Avoid recompiling/recreating the RT pipeline every frame after a hard failure.
	if (context->sceneRayTracingPipelineFailureLogged)
	{
		return false;
	}

	if (context->sceneRayTracingLibrary == nil)
	{
		NSString *source = [NSString stringWithUTF8String:kSceneHardwareRayTracingShaderSource];
		NSError *error = nil;
		id<MTLLibrary> library = [context->device newLibraryWithSource:source options:nil error:&error];
		if (library == nil)
		{
			NSString *reason = (error != nil && error.localizedDescription != nil) ? error.localizedDescription : @"unknown";
			LogOnce("WARN", &context->sceneRayTracingPipelineFailureLogged,
				"Failed to compile hardware ray tracing scene library: %s", [reason UTF8String]);
			return false;
		}
		context->sceneRayTracingLibrary = library;
	}

	id<MTLFunction> vertexFunction = [context->sceneRayTracingLibrary newFunctionWithName:@"sceneRayTracingVertex"];
	if (vertexFunction == nil)
	{
		LogOnce("WARN", &context->sceneRayTracingPipelineFailureLogged,
			"Failed to resolve hardware ray tracing vertex function");
		return false;
	}

	id<MTLFunction> fragmentFunction = [context->sceneRayTracingLibrary newFunctionWithName:@"sceneRayTracingFragment"];
	if (fragmentFunction == nil)
	{
		[vertexFunction release];
		LogOnce("WARN", &context->sceneRayTracingPipelineFailureLogged,
			"Failed to resolve hardware ray tracing fragment function");
		return false;
	}

	MTLRenderPipelineDescriptor *pipelineDescriptor = [[MTLRenderPipelineDescriptor alloc] init];
	pipelineDescriptor.label = @"MetalGpu Scene Hardware RT";
	pipelineDescriptor.vertexFunction = vertexFunction;
	pipelineDescriptor.fragmentFunction = fragmentFunction;
	pipelineDescriptor.colorAttachments[0].pixelFormat = MTLPixelFormatBGRA8Unorm;
	pipelineDescriptor.colorAttachments[0].blendingEnabled = NO;

	NSError *pipelineError = nil;
	id<MTLRenderPipelineState> pipelineState =
		[context->device newRenderPipelineStateWithDescriptor:pipelineDescriptor error:&pipelineError];
	[pipelineDescriptor release];
	[vertexFunction release];
	[fragmentFunction release];

	if (pipelineState == nil)
	{
		NSString *reason = (pipelineError != nil && pipelineError.localizedDescription != nil)
			? pipelineError.localizedDescription : @"unknown";
		LogOnce("WARN", &context->sceneRayTracingPipelineFailureLogged,
			"Failed to create hardware ray tracing scene pipeline state: %s", [reason UTF8String]);
		return false;
	}

	if (context->sceneRayTracingIntersectionFunctionTable == nil)
	{
		MTLIntersectionFunctionTableDescriptor *tableDescriptor =
			[MTLIntersectionFunctionTableDescriptor intersectionFunctionTableDescriptor];
		tableDescriptor.functionCount = 1;
		id<MTLIntersectionFunctionTable> table = nil;
		if (@available(macOS 12.0, *))
		{
			table = [pipelineState newIntersectionFunctionTableWithDescriptor:tableDescriptor
				stage:MTLRenderStageFragment];
		}
		if (table == nil)
		{
			[pipelineState release];
			LogOnce("WARN", &context->sceneRayTracingPipelineFailureLogged,
				"Failed to create hardware ray tracing intersection function table");
			return false;
		}

		[table setOpaqueTriangleIntersectionFunctionWithSignature:MTLIntersectionFunctionSignatureTriangleData
			atIndex:0];
		context->sceneRayTracingIntersectionFunctionTable = table;
	}

	context->sceneRayTracingPipelineState = pipelineState;
	return true;
}

static bool EnsureSceneTerrainSamplerState(MetalContext *context)
{
	if (context == nullptr || context->device == nil)
	{
		return false;
	}

	if (context->sceneTerrainSamplerState != nil)
	{
		return true;
	}

	MTLSamplerDescriptor *samplerDescriptor = [[MTLSamplerDescriptor alloc] init];
	samplerDescriptor.minFilter = MTLSamplerMinMagFilterLinear;
	samplerDescriptor.magFilter = MTLSamplerMinMagFilterLinear;
	samplerDescriptor.mipFilter = MTLSamplerMipFilterLinear;
	samplerDescriptor.sAddressMode = MTLSamplerAddressModeRepeat;
	samplerDescriptor.tAddressMode = MTLSamplerAddressModeRepeat;
	id<MTLSamplerState> samplerState = [context->device newSamplerStateWithDescriptor:samplerDescriptor];
	[samplerDescriptor release];
	if (samplerState == nil)
	{
		LogOnce("WARN", &context->sceneTerrainPipelineFailureLogged,
			"Failed to create terrain texture sampler state");
		return false;
	}

	context->sceneTerrainSamplerState = samplerState;
	return true;
}

static const uint32_t *GetSceneTerrainWhiteSlicePixels()
{
	static uint32_t whitePixels[kSceneTerrainTextureSlicePixels];
	static bool initialized = false;
	if (!initialized)
	{
		for (NSUInteger i = 0; i < kSceneTerrainTextureSlicePixels; ++i)
		{
			whitePixels[i] = 0xFFFFFFFFu;
		}
		initialized = true;
	}

	return whitePixels;
}

static void FillSceneTerrainTextureArrayWhite(id<MTLTexture> textureArray, NSUInteger sliceCount)
{
	if (textureArray == nil || sliceCount < 1)
	{
		return;
	}

	const uint32_t *whitePixels = GetSceneTerrainWhiteSlicePixels();
	MTLRegion region = MTLRegionMake2D(0, 0, kSceneTerrainTextureSliceSize, kSceneTerrainTextureSliceSize);
	for (NSUInteger slice = 0; slice < sliceCount; ++slice)
	{
		[textureArray replaceRegion:region
			mipmapLevel:0
			slice:slice
			withBytes:whitePixels
			bytesPerRow:kSceneTerrainTextureSliceSize * kUiBytesPerPixel
			bytesPerImage:kSceneTerrainTextureSliceBytes];
	}
}

static bool EnsureSceneTerrainTextureArray(MetalContext *context, NSUInteger sliceCount)
{
	if (context == nullptr || context->device == nil)
	{
		return false;
	}

	if (sliceCount < 1)
	{
		sliceCount = 1;
	}
	if (sliceCount > kSceneTerrainMaxTextureSlices)
	{
		sliceCount = kSceneTerrainMaxTextureSlices;
	}

	if (context->sceneTerrainTextureArray != nil && context->sceneTerrainTextureSliceCount == (int) sliceCount)
	{
		return true;
	}

	if (context->sceneTerrainTextureArray != nil)
	{
		[context->sceneTerrainTextureArray release];
		context->sceneTerrainTextureArray = nil;
		context->sceneTerrainTextureSliceCount = 0;
		context->sceneTerrainTextureAtlasVersion = -1;
	}

	MTLTextureDescriptor *textureDescriptor = [MTLTextureDescriptor
		texture2DDescriptorWithPixelFormat:MTLPixelFormatBGRA8Unorm
		width:kSceneTerrainTextureSliceSize
		height:kSceneTerrainTextureSliceSize
		mipmapped:YES];
	if (textureDescriptor == nil)
	{
		LogOnce("WARN", &context->sceneTerrainUploadFailureLogged,
			"Failed to create terrain texture array descriptor");
		return false;
	}

	textureDescriptor.textureType = MTLTextureType2DArray;
	textureDescriptor.arrayLength = sliceCount;
	textureDescriptor.usage = MTLTextureUsageShaderRead;
	textureDescriptor.storageMode = MTLStorageModeShared;

	id<MTLTexture> textureArray = [context->device newTextureWithDescriptor:textureDescriptor];
	if (textureArray == nil)
	{
		LogOnce("WARN", &context->sceneTerrainUploadFailureLogged,
			"Failed to allocate terrain texture array (slices=%lu)",
			(unsigned long) sliceCount);
		return false;
	}

	context->sceneTerrainTextureArray = textureArray;
	context->sceneTerrainTextureSliceCount = (int) sliceCount;
	context->sceneTerrainTextureAtlasVersion = -1;
	FillSceneTerrainTextureArrayWhite(textureArray, sliceCount);
	return true;
}

static bool ValidateSceneTextureAtlasPayload(JNIEnv *env, jintArray sceneTextureAtlasPixels, jint sceneTextureSliceCount)
{
	if (env == nullptr || sceneTextureAtlasPixels == nullptr || sceneTextureSliceCount < 1)
	{
		return false;
	}

	if (sceneTextureSliceCount > (jint) kSceneTerrainMaxTextureSlices)
	{
		return false;
	}

	const long long requiredPixels =
		(long long) sceneTextureSliceCount * (long long) kSceneTerrainTextureSlicePixels;
	const jsize arrayLength = env->GetArrayLength(sceneTextureAtlasPixels);
	if (arrayLength < 0)
	{
		return false;
	}

	return (long long) arrayLength >= requiredPixels;
}

static bool UploadSceneTerrainTextureAtlas(MetalContext *context, JNIEnv *env, id<MTLCommandBuffer> commandBuffer,
	jintArray sceneTextureAtlasPixels, jint sceneTextureSliceCount)
{
	if (context == nullptr || env == nullptr || commandBuffer == nil || sceneTextureAtlasPixels == nullptr
		|| sceneTextureSliceCount < 1)
	{
		return false;
	}

	if (!ValidateSceneTextureAtlasPayload(env, sceneTextureAtlasPixels, sceneTextureSliceCount))
	{
		return false;
	}

	NSUInteger clampedSliceCount = (NSUInteger) sceneTextureSliceCount;
	if (clampedSliceCount < 1)
	{
		clampedSliceCount = 1;
	}
	if (clampedSliceCount > kSceneTerrainMaxTextureSlices)
	{
		clampedSliceCount = kSceneTerrainMaxTextureSlices;
	}

	if (!EnsureSceneTerrainTextureArray(context, clampedSliceCount))
	{
		return false;
	}

	jint *atlasPixels = static_cast<jint *>(env->GetPrimitiveArrayCritical(sceneTextureAtlasPixels, nullptr));
	if (atlasPixels == nullptr)
	{
		LogThrottled("WARN", "metalgpu.scene_terrain.texture_atlas_lock_failed",
			"Failed to map terrain texture atlas payload");
		return false;
	}

	MTLRegion region = MTLRegionMake2D(0, 0, kSceneTerrainTextureSliceSize, kSceneTerrainTextureSliceSize);
	for (NSUInteger slice = 0; slice < clampedSliceCount; ++slice)
	{
		const void *slicePixels = atlasPixels + (slice * kSceneTerrainTextureSlicePixels);
		[context->sceneTerrainTextureArray replaceRegion:region
			mipmapLevel:0
			slice:slice
			withBytes:slicePixels
			bytesPerRow:kSceneTerrainTextureSliceSize * kUiBytesPerPixel
			bytesPerImage:kSceneTerrainTextureSliceBytes];
	}

	env->ReleasePrimitiveArrayCritical(sceneTextureAtlasPixels, atlasPixels, JNI_ABORT);

	// Generate mipmaps so repeating textured surfaces match RuneLite's stable minification behavior.
	id<MTLBlitCommandEncoder> blit = [commandBuffer blitCommandEncoder];
	if (blit != nil)
	{
		[blit generateMipmapsForTexture:context->sceneTerrainTextureArray];
		[blit endEncoding];
	}
	else
	{
		LogThrottled("WARN", "metalgpu.scene_terrain.mipmap_encoder_unavailable",
			"Failed to create terrain mipmap blit encoder; using base mip level only");
	}

	return true;
}

static bool PrepareSceneTerrainTextureAtlas(MetalContext *context, JNIEnv *env, id<MTLCommandBuffer> commandBuffer,
	jintArray sceneTextureAtlasPixels, jint sceneTextureSliceCount, jint sceneTextureAtlasVersion, jint *preparedSliceCount)
{
	if (context == nullptr || env == nullptr)
	{
		return false;
	}

	jint clampedSliceCount = sceneTextureSliceCount;
	if (clampedSliceCount < 1)
	{
		clampedSliceCount = 1;
	}
	if (clampedSliceCount > (jint) kSceneTerrainMaxTextureSlices)
	{
		clampedSliceCount = (jint) kSceneTerrainMaxTextureSlices;
	}
	if (preparedSliceCount != nullptr)
	{
		*preparedSliceCount = clampedSliceCount;
	}

	const bool hasTexturePayload = (sceneTextureAtlasPixels != nullptr && sceneTextureSliceCount > 0);
	if (hasTexturePayload)
	{
		const bool textureAtlasAlreadyUploaded =
			(context->sceneTerrainTextureArray != nil)
			&& (context->sceneTerrainTextureSliceCount == clampedSliceCount)
			&& (context->sceneTerrainTextureAtlasVersion == sceneTextureAtlasVersion);
		if (!textureAtlasAlreadyUploaded &&
			!UploadSceneTerrainTextureAtlas(context, env, commandBuffer, sceneTextureAtlasPixels, sceneTextureSliceCount))
		{
			return false;
		}
		if (!textureAtlasAlreadyUploaded)
		{
			context->sceneTerrainTextureAtlasVersion = sceneTextureAtlasVersion;
		}
		return true;
	}

	return EnsureSceneTerrainTextureArray(context, (NSUInteger) clampedSliceCount);
}

static bool EnsureSceneTerrainVertexBuffer(MetalContext *context, NSUInteger requiredBytes)
{
	if (context == nullptr || context->device == nil || requiredBytes == 0)
	{
		return false;
	}

	if (context->sceneTerrainVertexBuffer != nil && context->sceneTerrainVertexCapacityBytes >= requiredBytes)
	{
		return true;
	}

	if (context->sceneTerrainVertexBuffer != nil)
	{
		[context->sceneTerrainVertexBuffer release];
		context->sceneTerrainVertexBuffer = nil;
		context->sceneTerrainVertexCapacityBytes = 0;
	}

	id<MTLBuffer> vertexBuffer = [context->device newBufferWithLength:requiredBytes options:MTLResourceStorageModeShared];
	if (vertexBuffer == nil)
	{
		LogOnce("WARN", &context->sceneTerrainUploadFailureLogged,
			"Failed to allocate scene terrain vertex buffer (%lu bytes)", (unsigned long) requiredBytes);
		return false;
	}

	context->sceneTerrainVertexBuffer = vertexBuffer;
	context->sceneTerrainVertexCapacityBytes = requiredBytes;
	return true;
}

static bool EnsureSceneDepthResources(MetalContext *context, NSUInteger width, NSUInteger height)
{
	if (context == nullptr || context->device == nil || width < 1 || height < 1)
	{
		return false;
	}

	if (context->sceneDepthStencilState == nil)
	{
		MTLDepthStencilDescriptor *depthDescriptor = [[MTLDepthStencilDescriptor alloc] init];
		depthDescriptor.depthCompareFunction = MTLCompareFunctionGreaterEqual;
		depthDescriptor.depthWriteEnabled = YES;
		id<MTLDepthStencilState> depthState = [context->device newDepthStencilStateWithDescriptor:depthDescriptor];
		[depthDescriptor release];
		if (depthState == nil)
		{
			LogOnce("WARN", &context->sceneDepthFailureLogged, "Failed to create scene depth-stencil state");
			return false;
		}

		context->sceneDepthStencilState = depthState;
	}
	if (context->sceneDepthReadOnlyStencilState == nil)
	{
		MTLDepthStencilDescriptor *depthDescriptor = [[MTLDepthStencilDescriptor alloc] init];
		depthDescriptor.depthCompareFunction = MTLCompareFunctionGreaterEqual;
		depthDescriptor.depthWriteEnabled = NO;
		id<MTLDepthStencilState> depthState = [context->device newDepthStencilStateWithDescriptor:depthDescriptor];
		[depthDescriptor release];
		if (depthState == nil)
		{
			LogOnce("WARN", &context->sceneDepthFailureLogged, "Failed to create read-only scene depth-stencil state");
			return false;
		}

		context->sceneDepthReadOnlyStencilState = depthState;
	}

	if (context->sceneDepthTexture != nil &&
		context->sceneDepthTextureWidth == (int) width &&
		context->sceneDepthTextureHeight == (int) height)
	{
		return true;
	}

	if (context->sceneDepthTexture != nil)
	{
		[context->sceneDepthTexture release];
		context->sceneDepthTexture = nil;
		context->sceneDepthTextureWidth = 0;
		context->sceneDepthTextureHeight = 0;
	}

	MTLTextureDescriptor *depthTextureDescriptor =
		[MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatDepth32Float
			width:width
			height:height
			mipmapped:NO];
	if (depthTextureDescriptor == nil)
	{
		LogOnce("WARN", &context->sceneDepthFailureLogged, "Failed to create depth texture descriptor");
		return false;
	}

	depthTextureDescriptor.storageMode = MTLStorageModePrivate;
	depthTextureDescriptor.usage = MTLTextureUsageRenderTarget;
	id<MTLTexture> depthTexture = [context->device newTextureWithDescriptor:depthTextureDescriptor];
	if (depthTexture == nil)
	{
		LogOnce("WARN", &context->sceneDepthFailureLogged, "Failed to allocate depth texture (%lux%lu)",
			(unsigned long) width, (unsigned long) height);
		return false;
	}

	context->sceneDepthTexture = depthTexture;
	context->sceneDepthTextureWidth = (int) width;
	context->sceneDepthTextureHeight = (int) height;
	return true;
}

static void ReleaseUiStagingBuffers(MetalContext *context)
{
	if (context == nullptr)
	{
		return;
	}

	for (NSUInteger i = 0; i < kUiStagingBufferCount; ++i)
	{
		if (context->uiStagingBuffers[i] != nil)
		{
			[context->uiStagingBuffers[i] release];
			context->uiStagingBuffers[i] = nil;
		}
	}

	context->uiStagingCapacityBytes = 0;
	context->uiStagingRingIndex = 0;
}

static bool EnsureUiStagingBuffers(MetalContext *context, NSUInteger requiredBytes)
{
	if (context == nullptr || context->device == nil || requiredBytes == 0)
	{
		return false;
	}

	if (context->uiStagingCapacityBytes >= requiredBytes && context->uiStagingBuffers[0] != nil
		&& context->uiStagingBuffers[1] != nil
		&& context->uiStagingBuffers[2] != nil)
	{
		return true;
	}

	ReleaseUiStagingBuffers(context);
	for (NSUInteger i = 0; i < kUiStagingBufferCount; ++i)
	{
		id<MTLBuffer> buffer = [context->device newBufferWithLength:requiredBytes options:MTLResourceStorageModeShared];
		if (buffer == nil)
		{
			ReleaseUiStagingBuffers(context);
			LogOnce("WARN", &context->uiStagingBufferFailureLogged,
				"Failed to allocate UI staging buffer (index=%lu, bytes=%lu)",
				(unsigned long) i, (unsigned long) requiredBytes);
			return false;
		}

		context->uiStagingBuffers[i] = buffer;
	}

	context->uiStagingCapacityBytes = requiredBytes;
	context->uiStagingRingIndex = 0;
	return true;
}

static bool EnsureUiTexture(MetalContext *context, int uiWidth, int uiHeight, bool useStagedUiUpload)
{
	if (uiWidth < 1 || uiHeight < 1 || context->device == nil)
	{
		return false;
	}

	if (context->uiTexture != nil &&
		context->uiTextureWidth == uiWidth &&
		context->uiTextureHeight == uiHeight &&
		context->uiTextureUseStagedUpload == useStagedUiUpload)
	{
		return true;
	}

	ReleaseUiStagingBuffers(context);
	if (context->uiTexture != nil)
	{
		[context->uiTexture release];
		context->uiTexture = nil;
	}

	MTLTextureDescriptor *textureDescriptor = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:MTLPixelFormatBGRA8Unorm
		width:uiWidth
		height:uiHeight
		mipmapped:NO];
	if (textureDescriptor == nil)
	{
		LogOnce("WARN", &context->uiTextureFailureLogged, "Failed to create UI texture descriptor");
		return false;
	}

	textureDescriptor.usage = MTLTextureUsageShaderRead;
	textureDescriptor.storageMode = useStagedUiUpload ? MTLStorageModePrivate : MTLStorageModeShared;

	id<MTLTexture> texture = [context->device newTextureWithDescriptor:textureDescriptor];
	if (texture == nil)
	{
		LogOnce("WARN", &context->uiTextureFailureLogged, "Failed to create UI texture");
		return false;
	}

	context->uiTexture = texture;
	context->uiTextureWidth = uiWidth;
	context->uiTextureHeight = uiHeight;
	context->uiTextureUseStagedUpload = useStagedUiUpload;
	return true;
}

static bool RenderUiPassFromTexture(MetalContext *context, jint overlayColor, bool keyBlackTransparent,
	id<MTLRenderCommandEncoder> encoder)
{
	if (context == nullptr || encoder == nil)
	{
		return false;
	}

	if (!EnsureUiPipeline(context) || !EnsureUiSamplerState(context))
	{
		return false;
	}

	float overlayRgba[4];
	OverlayColorToFloat4(overlayColor, overlayRgba);
	float markerParams[4];
	markerParams[0] = IsCornerProofMarkerEnabled() ? 1.0f : 0.0f;
	markerParams[1] = 56.0f; // marker size (pixels)
	markerParams[2] = 6.0f;  // checker cell size (pixels)
	markerParams[3] = (float) ((context->totalFrames / 16u) & 1u); // slow blink/phase
	float uiCompositeParams[4];
	uiCompositeParams[0] = keyBlackTransparent ? 1.0f : 0.0f;
	uiCompositeParams[1] = 0.0f;
	uiCompositeParams[2] = 0.0f;
	uiCompositeParams[3] = 0.0f;

	[encoder setRenderPipelineState:context->uiPipelineState];
	[encoder setDepthStencilState:nil];
	[encoder setFragmentTexture:context->uiTexture atIndex:0];
	[encoder setFragmentSamplerState:context->uiSamplerState atIndex:0];
	[encoder setFragmentBytes:overlayRgba length:sizeof(overlayRgba) atIndex:0];
	[encoder setFragmentBytes:markerParams length:sizeof(markerParams) atIndex:1];
	[encoder setFragmentBytes:uiCompositeParams length:sizeof(uiCompositeParams) atIndex:2];
	[encoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
	return true;
}

enum SceneTriangleFailureKind
{
	kSceneTriangleFailureNone = 0,
	kSceneTriangleFailurePipelineInit,
	kSceneTriangleFailureDrawStage
};

static bool RenderSceneTestTrianglePass(MetalContext *context, id<MTLRenderCommandEncoder> encoder,
	SceneTriangleFailureKind *failureKind)
{
	if (context == nullptr || encoder == nil)
	{
		if (failureKind != nullptr)
		{
			*failureKind = kSceneTriangleFailureDrawStage;
		}
		return false;
	}

	if (!EnsureSceneTestTrianglePipeline(context))
	{
		if (failureKind != nullptr)
		{
			*failureKind = kSceneTriangleFailurePipelineInit;
		}
		return false;
	}

	[encoder setRenderPipelineState:context->sceneTrianglePipelineState];
	[encoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
	if (failureKind != nullptr)
	{
		*failureKind = kSceneTriangleFailureNone;
	}
	return true;
}

static bool ValidateSceneVertexPayload(JNIEnv *env, jfloatArray sceneVertices, jint sceneVertexCount)
{
	if (env == nullptr || sceneVertices == nullptr || sceneVertexCount < 3)
	{
		return false;
	}

	const long long requiredFloats = (long long) sceneVertexCount * (long long) kSceneTerrainVertexFloats;
	const jsize arrayLength = env->GetArrayLength(sceneVertices);
	if (arrayLength < 0)
	{
		return false;
	}

	return (long long) arrayLength >= requiredFloats;
}

static bool ValidateSceneCameraPayload(JNIEnv *env, jfloatArray sceneCameraParams)
{
	if (env == nullptr || sceneCameraParams == nullptr)
	{
		return false;
	}

	const jsize arrayLength = env->GetArrayLength(sceneCameraParams);
	return arrayLength >= (jsize) kSceneTerrainCameraParamFloats;
}

static bool UploadSceneTerrainVertexData(MetalContext *context, JNIEnv *env, jfloatArray sceneVertices, jint sceneVertexCount)
{
	if (context == nullptr || env == nullptr || sceneVertices == nullptr || sceneVertexCount < 3)
	{
		return false;
	}

	if (!ValidateSceneVertexPayload(env, sceneVertices, sceneVertexCount))
	{
		return false;
	}

	const NSUInteger requiredBytes = (NSUInteger) sceneVertexCount * kSceneTerrainVertexFloats * sizeof(float);
	if (!EnsureSceneTerrainVertexBuffer(context, requiredBytes))
	{
		return false;
	}

	jfloat *vertexData = static_cast<jfloat *>(env->GetPrimitiveArrayCritical(sceneVertices, nullptr));
	if (vertexData == nullptr)
	{
		LogThrottled("WARN", "metalgpu.scene_terrain.lock_failed", "Failed to map scene terrain vertex array");
		return false;
	}

	void *bufferContents = [context->sceneTerrainVertexBuffer contents];
	if (bufferContents == nullptr)
	{
		env->ReleasePrimitiveArrayCritical(sceneVertices, vertexData, JNI_ABORT);
		return false;
	}

	memcpy(bufferContents, vertexData, (size_t) requiredBytes);
	env->ReleasePrimitiveArrayCritical(sceneVertices, vertexData, JNI_ABORT);
	return true;
}

static bool BuildSceneHardwareRayTracingAccelerationStructure(MetalContext *context, id<MTLCommandBuffer> commandBuffer,
	jint sceneVertexCount)
{
	if (context == nullptr || commandBuffer == nil || sceneVertexCount < 3)
	{
		return false;
	}

	if (!SupportsHardwareRayTracing(context))
	{
		return false;
	}

	NSUInteger triangleCount = (NSUInteger) sceneVertexCount / 3u;
	if (triangleCount < 1u || context->sceneTerrainVertexBuffer == nil)
	{
		return false;
	}

	MTLAccelerationStructureTriangleGeometryDescriptor *geometryDescriptor =
		[MTLAccelerationStructureTriangleGeometryDescriptor descriptor];
	if (geometryDescriptor == nil)
	{
		return false;
	}

	geometryDescriptor.vertexBuffer = context->sceneTerrainVertexBuffer;
	geometryDescriptor.vertexBufferOffset = 0;
	geometryDescriptor.vertexStride = sizeof(float) * kSceneTerrainVertexFloats;
	geometryDescriptor.intersectionFunctionTableOffset = 0;
	if (@available(macOS 13.0, *))
	{
		geometryDescriptor.vertexFormat = MTLAttributeFormatFloat3;
	}
	geometryDescriptor.triangleCount = triangleCount;

	MTLPrimitiveAccelerationStructureDescriptor *accelerationDescriptor =
		[MTLPrimitiveAccelerationStructureDescriptor descriptor];
	if (accelerationDescriptor == nil)
	{
		return false;
	}
	accelerationDescriptor.geometryDescriptors = @[geometryDescriptor];
	accelerationDescriptor.usage = MTLAccelerationStructureUsagePreferFastBuild;

	MTLAccelerationStructureSizes sizes =
		[context->device accelerationStructureSizesWithDescriptor:accelerationDescriptor];
	if (sizes.accelerationStructureSize < 1 || sizes.buildScratchBufferSize < 1)
	{
		LogOnce("WARN", &context->sceneRayTracingBuildFailureLogged,
			"Hardware ray tracing acceleration structure sizing failed");
		return false;
	}

	if (context->sceneRayTracingAccelerationStructure == nil
		|| context->sceneRayTracingAccelerationStructureBytes < sizes.accelerationStructureSize)
	{
		if (context->sceneRayTracingAccelerationStructure != nil)
		{
			[context->sceneRayTracingAccelerationStructure release];
			context->sceneRayTracingAccelerationStructure = nil;
			context->sceneRayTracingAccelerationStructureBytes = 0;
		}

		id<MTLAccelerationStructure> accelerationStructure =
			[context->device newAccelerationStructureWithSize:sizes.accelerationStructureSize];
		if (accelerationStructure == nil)
		{
			LogOnce("WARN", &context->sceneRayTracingBuildFailureLogged,
				"Failed to allocate hardware ray tracing acceleration structure (%lu bytes)",
				(unsigned long) sizes.accelerationStructureSize);
			return false;
		}

		context->sceneRayTracingAccelerationStructure = accelerationStructure;
		context->sceneRayTracingAccelerationStructureBytes = sizes.accelerationStructureSize;
	}

	if (context->sceneRayTracingScratchBuffer == nil || context->sceneRayTracingScratchBytes < sizes.buildScratchBufferSize)
	{
		if (context->sceneRayTracingScratchBuffer != nil)
		{
			[context->sceneRayTracingScratchBuffer release];
			context->sceneRayTracingScratchBuffer = nil;
			context->sceneRayTracingScratchBytes = 0;
		}

		id<MTLBuffer> scratchBuffer =
			[context->device newBufferWithLength:sizes.buildScratchBufferSize options:MTLResourceStorageModePrivate];
		if (scratchBuffer == nil)
		{
			LogOnce("WARN", &context->sceneRayTracingBuildFailureLogged,
				"Failed to allocate hardware ray tracing scratch buffer (%lu bytes)",
				(unsigned long) sizes.buildScratchBufferSize);
			return false;
		}

		context->sceneRayTracingScratchBuffer = scratchBuffer;
		context->sceneRayTracingScratchBytes = sizes.buildScratchBufferSize;
	}

	id<MTLAccelerationStructureCommandEncoder> asEncoder = [commandBuffer accelerationStructureCommandEncoder];
	if (asEncoder == nil)
	{
		LogOnce("WARN", &context->sceneRayTracingBuildFailureLogged,
			"Failed to create hardware ray tracing acceleration-structure command encoder");
		return false;
	}

	[asEncoder buildAccelerationStructure:context->sceneRayTracingAccelerationStructure
		descriptor:accelerationDescriptor
		scratchBuffer:context->sceneRayTracingScratchBuffer
		scratchBufferOffset:0];
	[asEncoder endEncoding];
	context->sceneRayTracingTriangleCapacity = triangleCount;
	return true;
}

static bool RenderSceneHardwareRayTracingPass(MetalContext *context, id<MTLRenderCommandEncoder> encoder, MTLClearColor clearColor)
{
	if (context == nullptr || encoder == nil || context->sceneRayTracingAccelerationStructure == nil
		|| context->sceneRayTracingIntersectionFunctionTable == nil)
	{
		return false;
	}

	if (!EnsureSceneHardwareRayTracingPipeline(context))
	{
		return false;
	}

	[encoder setDepthStencilState:nil];
	[encoder setRenderPipelineState:context->sceneRayTracingPipelineState];
	[encoder setFragmentAccelerationStructure:context->sceneRayTracingAccelerationStructure atBufferIndex:0];
	[encoder setFragmentIntersectionFunctionTable:context->sceneRayTracingIntersectionFunctionTable atBufferIndex:1];
	float clearParams[4] = {(float) clearColor.red, (float) clearColor.green, (float) clearColor.blue, (float) clearColor.alpha};
	[encoder setFragmentBytes:clearParams length:sizeof(clearParams) atIndex:2];
	[encoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
	return true;
}

static bool RenderSceneTerrainPass(MetalContext *context, JNIEnv *env, jfloatArray sceneCameraParams,
	jfloatArray sceneVertices, jint sceneVertexCount,
	jint sceneTextureSliceCount, bool terrainTexturePrepared,
	bool depthEnabled, bool alphaPass, bool sortedNoDepthDepthWrite, bool uploadVertexData, id<MTLRenderCommandEncoder> encoder)
{
	if (context == nullptr || env == nullptr || encoder == nil || sceneVertices == nullptr || sceneVertexCount < 3
		|| sceneCameraParams == nullptr || !terrainTexturePrepared)
	{
		return false;
	}

	if (!EnsureSceneTerrainPipeline(context)
		|| !ValidateSceneVertexPayload(env, sceneVertices, sceneVertexCount)
		|| !ValidateSceneCameraPayload(env, sceneCameraParams))
	{
		return false;
	}
	if (!EnsureSceneTerrainSamplerState(context))
	{
		return false;
	}

	jint clampedSliceCount = sceneTextureSliceCount;
	if (clampedSliceCount < 1)
	{
		clampedSliceCount = 1;
	}
	if (clampedSliceCount > (jint) kSceneTerrainMaxTextureSlices)
	{
		clampedSliceCount = (jint) kSceneTerrainMaxTextureSlices;
	}

	if (!EnsureSceneTerrainTextureArray(context, (NSUInteger) clampedSliceCount))
	{
		return false;
	}

	if (uploadVertexData && !UploadSceneTerrainVertexData(context, env, sceneVertices, sceneVertexCount))
	{
		return false;
	}

	jfloat *cameraParamsData = static_cast<jfloat *>(env->GetPrimitiveArrayCritical(sceneCameraParams, nullptr));
	if (cameraParamsData == nullptr)
	{
		return false;
	}
	float sceneCameraParamCopy[kSceneTerrainCameraParamFloats];
	memcpy(sceneCameraParamCopy, cameraParamsData, sizeof(sceneCameraParamCopy));
	env->ReleasePrimitiveArrayCritical(sceneCameraParams, cameraParamsData, JNI_ABORT);

	id<MTLDepthStencilState> depthState = nil;
	if (depthEnabled)
	{
		depthState = alphaPass ? context->sceneDepthReadOnlyStencilState : context->sceneDepthStencilState;
	}
	[encoder setDepthStencilState:depthState];
	[encoder setRenderPipelineState:context->sceneTerrainPipelineState];
	[encoder setVertexBuffer:context->sceneTerrainVertexBuffer offset:0 atIndex:0];
	[encoder setVertexBytes:sceneCameraParamCopy length:sizeof(sceneCameraParamCopy) atIndex:1];
	[encoder setFragmentTexture:context->sceneTerrainTextureArray atIndex:0];
	[encoder setFragmentSamplerState:context->sceneTerrainSamplerState atIndex:0];
	float atlasParams[4] = {(float) clampedSliceCount, 0.f, 0.f, 0.f};
	float passParams[4] = {alphaPass ? 1.f : 0.f, 0.f, 0.f, 0.f};
	[encoder setFragmentBytes:atlasParams length:sizeof(atlasParams) atIndex:0];
	[encoder setFragmentBytes:passParams length:sizeof(passParams) atIndex:1];

	// Camera params slot p3.y carries dynamic-entity vertex start (or <0 when absent).
	// Camera params slot p3.z carries SORTED_NO_DEPTH dynamic segment start (or <0 when absent).
	int dynamicVertexStart = (int) sceneCameraParamCopy[13];
	int dynamicNoDepthVertexStart = (int) sceneCameraParamCopy[14];
	bool sortedNoDepthDepthWriteEnabled = sortedNoDepthDepthWrite && (((int) sceneCameraParamCopy[15]) != 0);
	if (dynamicVertexStart < 0 || dynamicVertexStart > sceneVertexCount)
	{
		dynamicVertexStart = -1;
	}
	if (dynamicNoDepthVertexStart < 0 || dynamicNoDepthVertexStart > sceneVertexCount)
	{
		dynamicNoDepthVertexStart = -1;
	}
	if (dynamicVertexStart < 0)
	{
		dynamicNoDepthVertexStart = -1;
	}
	else if (dynamicNoDepthVertexStart >= 0 && dynamicNoDepthVertexStart < dynamicVertexStart)
	{
		dynamicNoDepthVertexStart = dynamicVertexStart;
	}

	id<MTLDepthStencilState> readOnlyDepthState = depthEnabled ? context->sceneDepthReadOnlyStencilState : nil;

	if (dynamicVertexStart == 0 && dynamicNoDepthVertexStart != 0)
	{
		// Entire buffer is dynamic entities. Face visibility is handled by model upload order.
		[encoder setCullMode:MTLCullModeNone];
		[encoder setDepthStencilState:depthState];
		[encoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:(NSUInteger) sceneVertexCount];
	}
	else if (dynamicVertexStart >= 0 && dynamicVertexStart < sceneVertexCount)
	{
		// Static/terrain range first: cull backfaces for cleaner world geometry.
		if (dynamicVertexStart > 0)
		{
			[encoder setDepthStencilState:depthState];
			[encoder setCullMode:MTLCullModeBack];
			[encoder setFrontFacingWinding:MTLWindingCounterClockwise];
			[encoder drawPrimitives:MTLPrimitiveTypeTriangle
				vertexStart:0
				vertexCount:(NSUInteger) dynamicVertexStart];
		}

		// Depth-tested dynamic range (default render mode).
		int dynamicDepthEnd = sceneVertexCount;
		if (dynamicNoDepthVertexStart >= dynamicVertexStart && dynamicNoDepthVertexStart <= sceneVertexCount)
		{
			dynamicDepthEnd = dynamicNoDepthVertexStart;
		}
		if (dynamicDepthEnd > dynamicVertexStart)
		{
			[encoder setDepthStencilState:depthState];
			[encoder setCullMode:MTLCullModeNone];
			[encoder drawPrimitives:MTLPrimitiveTypeTriangle
				vertexStart:(NSUInteger) dynamicVertexStart
				vertexCount:(NSUInteger) (dynamicDepthEnd - dynamicVertexStart)];
		}

		// SORTED_NO_DEPTH dynamic range: keep depth test, disable depth writes (RuneLite vaoPO behavior).
		if (dynamicNoDepthVertexStart >= dynamicVertexStart && dynamicNoDepthVertexStart < sceneVertexCount)
		{
			[encoder setDepthStencilState:readOnlyDepthState];
			[encoder setCullMode:MTLCullModeNone];
			[encoder drawPrimitives:MTLPrimitiveTypeTriangle
				vertexStart:(NSUInteger) dynamicNoDepthVertexStart
				vertexCount:(NSUInteger) (sceneVertexCount - dynamicNoDepthVertexStart)];

			if (!alphaPass && depthEnabled && sortedNoDepthDepthWriteEnabled)
			{
				if (EnsureSceneTerrainDepthWritePipeline(context))
				{
					[encoder setRenderPipelineState:context->sceneTerrainDepthWritePipelineState];
					[encoder setDepthStencilState:depthState];
					[encoder setCullMode:MTLCullModeNone];
					[encoder drawPrimitives:MTLPrimitiveTypeTriangle
						vertexStart:(NSUInteger) dynamicNoDepthVertexStart
						vertexCount:(NSUInteger) (sceneVertexCount - dynamicNoDepthVertexStart)];
					[encoder setRenderPipelineState:context->sceneTerrainPipelineState];
					LogThrottled("INFO", "metalgpu.scene_terrain.no_depth_depth_write",
						"Sorted-no-depth depth-writeback enabled: vertex range=[%d,%d) depthEnabled=%d",
						dynamicNoDepthVertexStart,
						sceneVertexCount,
						depthEnabled ? 1 : 0);
				}
			}
		}
	}
	else
	{
		// No dynamic segment: default world-only culling.
		[encoder setDepthStencilState:depthState];
		[encoder setCullMode:MTLCullModeBack];
		[encoder setFrontFacingWinding:MTLWindingCounterClockwise];
		[encoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:(NSUInteger) sceneVertexCount];
	}
	return true;
}

static bool UploadUiToTextureWithReplace(MetalContext *context, JNIEnv *env, jintArray uiPixels, jint uiWidth, jint uiHeight)
{
	if (context == nullptr || env == nullptr || uiPixels == nullptr || uiWidth < 1 || uiHeight < 1)
	{
		return false;
	}

	if (!EnsureUiTexture(context, uiWidth, uiHeight, false))
	{
		LogOnce("WARN", &context->uiUploadFailureLogged, "Failed to ensure UI texture for replaceRegion upload");
		return false;
	}

	jint *pixels = static_cast<jint *>(env->GetPrimitiveArrayCritical(uiPixels, nullptr));
	if (pixels == nullptr)
	{
		LogThrottled("WARN", "metalgpu.ui.upload.lock_failed", "Failed to map UI pixel array");
		return false;
	}

	MTLRegion region = MTLRegionMake2D(0, 0, uiWidth, uiHeight);
	NSUInteger bytesPerRow = (NSUInteger) uiWidth * kUiBytesPerPixel;
	[context->uiTexture replaceRegion:region mipmapLevel:0 withBytes:pixels bytesPerRow:bytesPerRow];
	env->ReleasePrimitiveArrayCritical(uiPixels, pixels, JNI_ABORT);
	return true;
}

static bool RenderUiPassWithReplace(MetalContext *context, JNIEnv *env, jintArray uiPixels, jint uiWidth, jint uiHeight, jint overlayColor,
	bool keyBlackTransparent, id<MTLRenderCommandEncoder> encoder, uint64_t *outUploadNanos, uint64_t *outDrawNanos)
{
	if (context == nullptr || env == nullptr || encoder == nil || uiPixels == nullptr || uiWidth < 1 || uiHeight < 1)
	{
		return false;
	}

	const uint64_t uploadStartNanos = NowNanos();
	uint64_t uploadNanos = 0;
	if (!UploadUiToTextureWithReplace(context, env, uiPixels, uiWidth, uiHeight))
	{
		uploadNanos = 0;
		if (outUploadNanos != nullptr)
		{
			*outUploadNanos = uploadNanos;
		}
		if (outDrawNanos != nullptr)
		{
			*outDrawNanos = 0;
		}
		return false;
	}
	uploadNanos = NowNanos() - uploadStartNanos;
	if (outUploadNanos != nullptr)
	{
		*outUploadNanos = uploadNanos;
	}

	const uint64_t drawStartNanos = NowNanos();
	uint64_t drawNanos = 0;

	const bool drawSucceeded = RenderUiPassFromTexture(context, overlayColor, keyBlackTransparent, encoder);
	if (outDrawNanos != nullptr)
	{
		drawNanos = drawSucceeded ? (NowNanos() - drawStartNanos) : 0;
		*outDrawNanos = drawNanos;
	}

	return drawSucceeded;
}

static bool UploadUiToTextureWithStaging(MetalContext *context, JNIEnv *env, jintArray uiPixels, jint uiWidth, jint uiHeight,
	id<MTLCommandBuffer> commandBuffer)
{
	if (context == nullptr || env == nullptr || commandBuffer == nil || uiPixels == nullptr || uiWidth < 1 || uiHeight < 1)
	{
		return false;
	}

	if (!EnsureUiTexture(context, uiWidth, uiHeight, true))
	{
		LogOnce("WARN", &context->uiUploadFailureLogged, "Failed to ensure UI texture for staged upload");
		return false;
	}

	const NSUInteger unalignedBytesPerRow = (NSUInteger) uiWidth * kUiBytesPerPixel;
	const NSUInteger alignedBytesPerRow = (unalignedBytesPerRow + 255u) & ~255u;
	const NSUInteger bytesPerImage = alignedBytesPerRow * (NSUInteger) uiHeight;
	const NSUInteger payloadBytes = bytesPerImage;
	if (!EnsureUiStagingBuffers(context, payloadBytes))
	{
		return false;
	}

	jint *pixels = static_cast<jint *>(env->GetPrimitiveArrayCritical(uiPixels, nullptr));
	if (pixels == nullptr)
	{
		LogThrottled("WARN", "metalgpu.ui.upload.lock_failed", "Failed to map UI pixel array");
		return false;
	}

	void *stagingMemory = [context->uiStagingBuffers[context->uiStagingRingIndex] contents];
	if (stagingMemory == nullptr)
	{
		env->ReleasePrimitiveArrayCritical(uiPixels, pixels, JNI_ABORT);
		return false;
	}

	const uint8_t *sourceBytes = reinterpret_cast<const uint8_t *>(pixels);
	uint8_t *destinationBytes = reinterpret_cast<uint8_t *>(stagingMemory);
	if (alignedBytesPerRow == unalignedBytesPerRow)
	{
		memcpy(destinationBytes, sourceBytes, (size_t) payloadBytes);
	}
	else
	{
		for (jint row = 0; row < uiHeight; ++row)
		{
			memcpy(destinationBytes + ((size_t) row * (size_t) alignedBytesPerRow),
				sourceBytes + ((size_t) row * (size_t) unalignedBytesPerRow),
				(size_t) unalignedBytesPerRow);
		}
	}
	env->ReleasePrimitiveArrayCritical(uiPixels, pixels, JNI_ABORT);

	id<MTLBlitCommandEncoder> blitEncoder = [commandBuffer blitCommandEncoder];
	if (blitEncoder == nil)
	{
		LogThrottled("WARN", "metalgpu.ui.staged.blit_encoder", "Failed to create blit command encoder for UI upload");
		context->uiStagingUploadFailureLogged = true;
		return false;
	}

	MTLOrigin sourceOrigin = MTLOriginMake(0, 0, 0);
	MTLOrigin destinationOrigin = MTLOriginMake(0, 0, 0);
	MTLSize copySize = MTLSizeMake(uiWidth, uiHeight, 1);
	id<MTLBuffer> sourceBuffer = context->uiStagingBuffers[context->uiStagingRingIndex];
	[blitEncoder copyFromBuffer:sourceBuffer
		sourceOffset:0
		sourceBytesPerRow:alignedBytesPerRow
		sourceBytesPerImage:bytesPerImage
		sourceSize:copySize
		toTexture:context->uiTexture
		destinationSlice:0
		destinationLevel:0
		destinationOrigin:destinationOrigin];
	[blitEncoder endEncoding];

	context->uiStagingRingIndex = (context->uiStagingRingIndex + 1) % kUiStagingBufferCount;

	return true;
}

static bool ValidateUiPixelPayload(JNIEnv *env, jintArray uiPixels, jint uiWidth, jint uiHeight)
{
	if (env == nullptr || uiPixels == nullptr || uiWidth < 1 || uiHeight < 1)
	{
		return false;
	}

	if (uiWidth > INT_MAX / uiHeight)
	{
		return false;
	}

	const long long pixelCount = (long long) uiWidth * (long long) uiHeight;
	const jsize arrayLength = env->GetArrayLength(uiPixels);
	if (arrayLength < 0)
	{
		return false;
	}

	return (long long) arrayLength >= pixelCount;
}

static void DestroyMetalContext(JNIEnv *env, MetalContext *context)
{
	if (context == nullptr)
	{
		return;
	}

	if (context->canvasGlobalRef != nullptr)
	{
		// Avoid JAWT surface operations during teardown. The canvas may already be
		// disposed and JAWT detach can crash the JVM on macOS.
		env->DeleteGlobalRef(context->canvasGlobalRef);
		context->canvasGlobalRef = nullptr;
	}

	if (context->uiTexture != nil)
	{
		[context->uiTexture release];
		context->uiTexture = nil;
	}

	ReleaseUiStagingBuffers(context);

	if (context->uiSamplerState != nil)
	{
		[context->uiSamplerState release];
		context->uiSamplerState = nil;
	}

	if (context->sceneTrianglePipelineState != nil)
	{
		[context->sceneTrianglePipelineState release];
		context->sceneTrianglePipelineState = nil;
	}

	if (context->sceneTriangleLibrary != nil)
	{
		[context->sceneTriangleLibrary release];
		context->sceneTriangleLibrary = nil;
	}

	if (context->sceneTerrainPipelineState != nil)
	{
		[context->sceneTerrainPipelineState release];
		context->sceneTerrainPipelineState = nil;
	}
	if (context->sceneTerrainDepthWritePipelineState != nil)
	{
		[context->sceneTerrainDepthWritePipelineState release];
		context->sceneTerrainDepthWritePipelineState = nil;
	}

	if (context->sceneTerrainLibrary != nil)
	{
		[context->sceneTerrainLibrary release];
		context->sceneTerrainLibrary = nil;
	}

	if (context->sceneRayTracingPipelineState != nil)
	{
		[context->sceneRayTracingPipelineState release];
		context->sceneRayTracingPipelineState = nil;
	}

	if (context->sceneRayTracingLibrary != nil)
	{
		[context->sceneRayTracingLibrary release];
		context->sceneRayTracingLibrary = nil;
	}

	if (context->sceneRayTracingIntersectionFunctionTable != nil)
	{
		[context->sceneRayTracingIntersectionFunctionTable release];
		context->sceneRayTracingIntersectionFunctionTable = nil;
	}

	if (context->sceneTerrainTextureArray != nil)
	{
		[context->sceneTerrainTextureArray release];
		context->sceneTerrainTextureArray = nil;
		context->sceneTerrainTextureSliceCount = 0;
	}

	if (context->sceneTerrainSamplerState != nil)
	{
		[context->sceneTerrainSamplerState release];
		context->sceneTerrainSamplerState = nil;
	}

	if (context->sceneTerrainVertexBuffer != nil)
	{
		[context->sceneTerrainVertexBuffer release];
		context->sceneTerrainVertexBuffer = nil;
		context->sceneTerrainVertexCapacityBytes = 0;
	}

	if (context->sceneRayTracingAccelerationStructure != nil)
	{
		[context->sceneRayTracingAccelerationStructure release];
		context->sceneRayTracingAccelerationStructure = nil;
		context->sceneRayTracingAccelerationStructureBytes = 0;
		context->sceneRayTracingTriangleCapacity = 0;
	}

	if (context->sceneRayTracingScratchBuffer != nil)
	{
		[context->sceneRayTracingScratchBuffer release];
		context->sceneRayTracingScratchBuffer = nil;
		context->sceneRayTracingScratchBytes = 0;
	}

	if (context->sceneDepthTexture != nil)
	{
		[context->sceneDepthTexture release];
		context->sceneDepthTexture = nil;
		context->sceneDepthTextureWidth = 0;
		context->sceneDepthTextureHeight = 0;
	}

	if (context->sceneDepthStencilState != nil)
	{
		[context->sceneDepthStencilState release];
		context->sceneDepthStencilState = nil;
	}
	if (context->sceneDepthReadOnlyStencilState != nil)
	{
		[context->sceneDepthReadOnlyStencilState release];
		context->sceneDepthReadOnlyStencilState = nil;
	}

	if (context->uiPipelineState != nil)
	{
		[context->uiPipelineState release];
		context->uiPipelineState = nil;
	}

	if (context->uiLibrary != nil)
	{
		[context->uiLibrary release];
		context->uiLibrary = nil;
	}

	if (context->layer != nil)
	{
		RunOnMainThreadSync(^{
			[context->layer removeFromSuperlayer];
			[context->layer release];
		});
		context->layer = nil;
	}

	if (context->hostLayer != nil)
	{
		RunOnMainThreadSync(^{
			[context->hostLayer removeFromSuperlayer];
			[context->hostLayer release];
		});
		context->hostLayer = nil;
	}

	if (context->commandQueue != nil)
	{
		[context->commandQueue release];
		context->commandQueue = nil;
	}

	if (context->device != nil)
	{
		[context->device release];
		context->device = nil;
	}

	if (context->inflightSemaphore != nullptr)
	{
		dispatch_release(context->inflightSemaphore);
		context->inflightSemaphore = nullptr;
	}

	delete context;
}

extern "C" JNIEXPORT jlong JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_initialize
  (JNIEnv *env, jclass cls, jobject canvas, jint widthPixels, jint heightPixels, jfloat scaleX, jfloat scaleY)
{
	(void) cls;

	if (env == nullptr || canvas == nullptr)
	{
		LogLine("ERROR", "initialize called with null env/canvas");
		return 0;
	}

	MetalContext *context = new (std::nothrow) MetalContext();
	if (context == nullptr)
	{
		LogLine("ERROR", "Failed to allocate MetalContext");
		return 0;
	}

	context->layer = nil;
	context->hostLayer = nil;
	context->device = nil;
	context->commandQueue = nil;
	context->uiPipelineState = nil;
	context->sceneTrianglePipelineState = nil;
	context->sceneTriangleLibrary = nil;
	context->sceneTerrainPipelineState = nil;
	context->sceneTerrainDepthWritePipelineState = nil;
	context->sceneTerrainLibrary = nil;
	context->sceneRayTracingPipelineState = nil;
	context->sceneRayTracingLibrary = nil;
	context->sceneRayTracingIntersectionFunctionTable = nil;
	context->sceneTerrainTextureArray = nil;
	context->sceneTerrainSamplerState = nil;
	context->uiLibrary = nil;
	context->uiTexture = nil;
	context->uiSamplerState = nil;
	context->sceneTerrainVertexBuffer = nil;
	context->sceneRayTracingAccelerationStructure = nil;
	context->sceneRayTracingScratchBuffer = nil;
	context->sceneDepthTexture = nil;
	context->sceneDepthStencilState = nil;
	context->sceneDepthReadOnlyStencilState = nil;
	context->uiStagingCapacityBytes = 0;
	context->uiStagingRingIndex = 0;
	context->sceneTerrainVertexCapacityBytes = 0;
	context->sceneRayTracingAccelerationStructureBytes = 0;
	context->sceneRayTracingScratchBytes = 0;
	context->sceneRayTracingTriangleCapacity = 0;
	context->sceneDepthTextureWidth = 0;
	context->sceneDepthTextureHeight = 0;
	context->sceneTerrainTextureSliceCount = 0;
	context->sceneTerrainTextureAtlasVersion = -1;
	context->uiTextureUseStagedUpload = false;
	context->uiStagingBufferFailureLogged = false;
	context->uiStagingUploadFailureLogged = false;
	context->uiStagingBuffers[0] = nil;
	context->uiStagingBuffers[1] = nil;
	context->uiStagingBuffers[2] = nil;
	context->inflightSemaphore = nullptr;
	context->canvasGlobalRef = nullptr;
	context->widthPixels = 1;
	context->heightPixels = 1;
	context->scaleX = 1.f;
	context->scaleY = 1.f;
	context->insetOffsetX = 0;
	context->insetOffsetY = 0;
	context->uiTextureWidth = 0;
	context->uiTextureHeight = 0;
	context->uiTextureFailureLogged = false;
	context->uiPipelineFailureLogged = false;
	context->sceneTrianglePipelineFailureLogged = false;
	context->sceneTerrainPipelineFailureLogged = false;
	context->sceneTerrainUploadFailureLogged = false;
	context->sceneRayTracingPipelineFailureLogged = false;
	context->sceneRayTracingBuildFailureLogged = false;
	context->sceneDepthFailureLogged = false;
	context->uiUploadFailureLogged = false;
	context->uiSamplerFailureLogged = false;
	context->sceneRayTracingSupportChecked = false;
	context->sceneRayTracingSupported = false;
	context->sceneRayTracingSupportLogged = false;
	context->sceneRayTracingUnsupportedLogged = false;
	context->totalFrames = 0;
	context->nextDrawableNilCount = 0;
	context->invalidUiPayloadCount = 0;
	context->stagedAttemptCount = 0;
	context->stagedUploadSuccessCount = 0;
	context->stagedUploadFailCount = 0;
	context->stagedDrawSuccessCount = 0;
	context->stagedDrawFailCount = 0;
	context->replaceDrawSuccessCount = 0;
	context->replaceDrawFailCount = 0;
	context->sceneTriangleAttemptCount = 0;
	context->sceneTriangleSuccessCount = 0;
	context->sceneTriangleFailCount = 0;
	context->sceneTerrainAttemptCount = 0;
	context->sceneTerrainSuccessCount = 0;
	context->sceneTerrainFailCount = 0;
	context->sceneRayTracingAttemptCount = 0;
	context->sceneRayTracingSuccessCount = 0;
	context->sceneRayTracingFailCount = 0;
	context->clearOnlyFrameCount = 0;
	context->drawableTextureNilCount = 0;
	context->commandBufferNilCount = 0;
	context->renderPassDescriptorNilCount = 0;
	context->encoderNilCount = 0;
	context->contentsChangedSignalCount = 0;
	context->contentsChangedMissCount = 0;
	context->consecutiveStagedFailures = 0;
	context->stagedCooldownFramesRemaining = 0;
	context->layerRepairChecks = 0;
	context->layerRepairAttempts = 0;
	context->layerRepairSuccesses = 0;
	context->layerVisibilityRepairs = 0;
	context->contentsChangedAvailabilityLogged = false;
	context->contentsChangedSupported = false;
	context->followDisplayRefresh = true;
	context->presentCount = 0;
	context->presentWindowFrames = 0;
	context->presentWindowStartNanos = 0;
	context->lastPresentNanos = 0;
	context->presentFps = 0.0;
	context->presentFrameMs = 0.0;
	context->nativeFrameMs = 0.0;
	context->nativeSceneMs = 0.0;
	context->nativeUiUploadMs = 0.0;
	context->nativeUiDrawMs = 0.0;

	context->canvasGlobalRef = env->NewGlobalRef(canvas);
	if (context->canvasGlobalRef == nullptr)
	{
		LogLine("ERROR", "Failed to create global canvas reference");
		DestroyMetalContext(env, context);
		return 0;
	}

	context->hostLayer = nil;

	context->layer = [[CAMetalLayer alloc] init];
	if (context->layer == nil)
	{
		LogLine("ERROR", "Failed to create CAMetalLayer");
		DestroyMetalContext(env, context);
		return 0;
	}

	context->device = MTLCreateSystemDefaultDevice();
	if (context->device == nil)
	{
		LogLine("ERROR", "Failed to create MTLDevice");
		DestroyMetalContext(env, context);
		return 0;
	}

	context->commandQueue = [context->device newCommandQueue];
	if (context->commandQueue == nil)
	{
		LogLine("ERROR", "Failed to create MTLCommandQueue");
		DestroyMetalContext(env, context);
		return 0;
	}

	context->inflightSemaphore = dispatch_semaphore_create(3);
	if (context->inflightSemaphore == nullptr)
	{
		LogLine("ERROR", "Failed to create inflight semaphore");
		DestroyMetalContext(env, context);
		return 0;
	}

	context->layer.device = context->device;
	context->layer.pixelFormat = MTLPixelFormatBGRA8Unorm;
	context->layer.framebufferOnly = YES;
	context->layer.opaque = YES;
	context->layer.hidden = NO;
	context->layer.opacity = 1.0f;
	context->layer.zPosition = 1000000.0f;
	context->layer.contentsGravity = kCAGravityResize;
	context->layer.needsDisplayOnBoundsChange = NO;
	ConfigurePresentationMode(context, true);

	CALayer *attachmentLayer = (context->hostLayer != nil) ? context->hostLayer : (CALayer *) context->layer;
	if (!AttachLayerToCanvas(env, context, context->canvasGlobalRef, attachmentLayer))
	{
		LogLine("ERROR", "Failed to attach CAMetalLayer to canvas");
		DestroyMetalContext(env, context);
		return 0;
	}

	ApplyLayerGeometry(context, widthPixels, heightPixels, scaleX, scaleY);
	LogLine("INFO", "Initialize success: %dx%d scale %.2fx%.2f",
		context->widthPixels, context->heightPixels, context->scaleX, context->scaleY);

	{
		std::lock_guard<std::mutex> lock(gContextLock);
		gLiveContexts.insert(context);
	}

	return (jlong) (uintptr_t) context;
}

extern "C" JNIEXPORT void JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_resize
  (JNIEnv *env, jclass cls, jlong backendHandle, jint widthPixels, jint heightPixels, jfloat scaleX, jfloat scaleY)
{
	(void) cls;

	if (backendHandle == 0)
	{
		LogThrottled("WARN", "metalgpu.resize.invalid_handle", "resize called with invalid handle");
		return;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		LogThrottled("WARN", "metalgpu.resize.invalid_handle", "resize called with invalid handle");
		return;
	}

	ApplyLayerGeometry(context, widthPixels, heightPixels, scaleX, scaleY);
	if (!UpdateLayerFrameFromCanvas(env, context, context->canvasGlobalRef))
	{
		LogThrottled("WARN", "metalgpu.resize.frame_update_failed",
			"Resize frame update failed (continuing with existing layer geometry)");
	}
	LogLine("INFO", "Resize applied: %dx%d scale %.2fx%.2f drawable %.0fx%.0f",
		context->widthPixels,
		context->heightPixels,
		context->scaleX,
		context->scaleY,
		context->layer.drawableSize.width,
		context->layer.drawableSize.height);
}

extern "C" JNIEXPORT void JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_configureInsets
  (JNIEnv *env, jclass cls, jlong backendHandle, jint offsetX, jint offsetY)
{
	(void) cls;

	if (backendHandle == 0)
	{
		LogThrottled("WARN", "metalgpu.insets.invalid_handle", "configureInsets called with invalid handle");
		return;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		LogThrottled("WARN", "metalgpu.insets.invalid_handle", "configureInsets called with invalid handle");
		return;
	}

	context->insetOffsetX = offsetX;
	context->insetOffsetY = offsetY;
	if (!UpdateLayerFrameFromCanvas(env, context, context->canvasGlobalRef))
	{
		LogThrottled("WARN", "metalgpu.insets.frame_update_failed",
			"Insets frame update failed (continuing with existing layer geometry)");
	}
	LogThrottled("INFO", "metalgpu.insets.updated", "Insets updated: x=%d y=%d", offsetX, offsetY);
}

extern "C" JNIEXPORT void JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_configurePresentation
  (JNIEnv *env, jclass cls, jlong backendHandle, jboolean followDisplayRefresh)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		LogThrottled("WARN", "metalgpu.presentation.invalid_handle",
			"configurePresentation called with invalid handle");
		return;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		LogThrottled("WARN", "metalgpu.presentation.invalid_handle",
			"configurePresentation called with invalid handle");
		return;
	}

	ConfigurePresentationMode(context, followDisplayRefresh == JNI_TRUE);
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getPresentFps
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->presentFps;
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getPresentFrameMs
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->presentFrameMs;
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getNativeFrameMs
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> lock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->nativeFrameMs;
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getNativeSceneMs
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> lock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->nativeSceneMs;
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getNativeUiUploadMs
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> lock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->nativeUiUploadMs;
}

extern "C" JNIEXPORT jdouble JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_getNativeUiDrawMs
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) env;
	(void) cls;

	if (backendHandle == 0)
	{
		return 0.0;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> lock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		return 0.0;
	}

	return context->nativeUiDrawMs;
}

extern "C" JNIEXPORT void JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_clearPresent
  (JNIEnv *env, jclass cls, jlong backendHandle, jint overlayColor, jintArray uiPixels, jint uiWidth, jint uiHeight,
	jboolean useStagedUiUpload, jboolean sceneTestTriangleEnabled, jboolean forceClearOverlayColor,
	jboolean nativeDepthTestEnabled, jboolean nativeAlphaPassEnabled, jboolean nativeUiKeyBlackCompositeEnabled,
	jboolean nativeHardwareRayTracingEnabled,
	jfloatArray sceneCameraParams,
	jfloatArray sceneVertices, jint sceneVertexCount,
	jintArray sceneTextureAtlasPixels, jint sceneTextureSliceCount, jint sceneTextureAtlasVersion)
{
	(void) cls;

	if (backendHandle == 0)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_handle", "clearPresent called with invalid handle");
		return;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	std::lock_guard<std::mutex> liveLock(gContextLock);
	auto it = gLiveContexts.find(context);
	if (it == gLiveContexts.end() || context == nullptr)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_handle", "clearPresent called with invalid handle");
		return;
	}

	if (context->layer == nil || context->commandQueue == nil || context->inflightSemaphore == nullptr)
	{
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}
	const uint64_t frameStartNanos = NowNanos();
	uint64_t sceneNanos = 0;
	uint64_t uiUploadNanos = 0;
	uint64_t uiDrawNanos = 0;

	++context->totalFrames;
	if (context->totalFrames <= 3 || (context->totalFrames % 120 == 0))
	{
		EnsureLayerAttachment(env, context, false);
	}
	if (context->totalFrames % 300 == 0)
	{
			LogThrottled("INFO", "metalgpu.clearPresent.health_summary",
				"frame=%llu drawableNil=%llu invalidPayload=%llu stagedAttempts=%llu stagedUpload=%llu/%llu stagedDraw=%llu/%llu "
				"replaceDraw=%llu/%llu sceneTriangle=%llu/%llu/%llu sceneTerrain=%llu/%llu/%llu sceneRT=%llu/%llu/%llu clearOnly=%llu drawableTextureNil=%llu commandBufferNil=%llu "
				"renderPassNil=%llu encoderNil=%llu contentsChanged=%llu/%llu cooldown=%u consecutiveFailures=%u "
				"layerChecks=%llu layerAttach=%llu/%llu layerVisibilityRepairs=%llu",
				(unsigned long long) context->totalFrames,
				(unsigned long long) context->nextDrawableNilCount,
			(unsigned long long) context->invalidUiPayloadCount,
			(unsigned long long) context->stagedAttemptCount,
			(unsigned long long) context->stagedUploadSuccessCount,
			(unsigned long long) context->stagedUploadFailCount,
			(unsigned long long) context->stagedDrawSuccessCount,
			(unsigned long long) context->stagedDrawFailCount,
			(unsigned long long) context->replaceDrawSuccessCount,
			(unsigned long long) context->replaceDrawFailCount,
				(unsigned long long) context->sceneTriangleAttemptCount,
				(unsigned long long) context->sceneTriangleSuccessCount,
				(unsigned long long) context->sceneTriangleFailCount,
				(unsigned long long) context->sceneTerrainAttemptCount,
				(unsigned long long) context->sceneTerrainSuccessCount,
				(unsigned long long) context->sceneTerrainFailCount,
				(unsigned long long) context->sceneRayTracingAttemptCount,
				(unsigned long long) context->sceneRayTracingSuccessCount,
				(unsigned long long) context->sceneRayTracingFailCount,
				(unsigned long long) context->clearOnlyFrameCount,
				(unsigned long long) context->drawableTextureNilCount,
				(unsigned long long) context->commandBufferNilCount,
				(unsigned long long) context->renderPassDescriptorNilCount,
				(unsigned long long) context->encoderNilCount,
				(unsigned long long) context->contentsChangedSignalCount,
				(unsigned long long) context->contentsChangedMissCount,
				context->stagedCooldownFramesRemaining,
				context->consecutiveStagedFailures,
				(unsigned long long) context->layerRepairChecks,
			(unsigned long long) context->layerRepairSuccesses,
				(unsigned long long) context->layerRepairAttempts,
				(unsigned long long) context->layerVisibilityRepairs);
		}

		if (context->totalFrames <= 3 || (context->totalFrames % 120 == 0))
		{
			LogLine("INFO",
				"frameTick frame=%llu overlay=0x%08x forceClear=%d sceneTest=%d scenePayload=%d sceneTextureSlices=%d sceneTextureVer=%d uiPayload=%d depth=%d alpha=%d keyBlack=%d rt=%d drawableSize=%.0fx%.0f",
				(unsigned long long) context->totalFrames,
				(uint32_t) overlayColor,
				forceClearOverlayColor == JNI_TRUE ? 1 : 0,
				sceneTestTriangleEnabled == JNI_TRUE ? 1 : 0,
				(sceneVertices != nullptr && sceneVertexCount > 0) ? 1 : 0,
				(int) sceneTextureSliceCount,
				(int) sceneTextureAtlasVersion,
				(uiPixels != nullptr && uiWidth > 0 && uiHeight > 0) ? 1 : 0,
				nativeDepthTestEnabled == JNI_TRUE ? 1 : 0,
				nativeAlphaPassEnabled == JNI_TRUE ? 1 : 0,
				nativeUiKeyBlackCompositeEnabled == JNI_TRUE ? 1 : 0,
				nativeHardwareRayTracingEnabled == JNI_TRUE ? 1 : 0,
				context->layer.drawableSize.width,
				context->layer.drawableSize.height);
		}

	dispatch_semaphore_t inflightSemaphore = context->inflightSemaphore;
	if (dispatch_semaphore_wait(inflightSemaphore, DISPATCH_TIME_NOW) != 0)
	{
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}

	id<CAMetalDrawable> drawable = [context->layer nextDrawable];
	if (drawable == nil)
	{
		++context->nextDrawableNilCount;
		dispatch_semaphore_signal(inflightSemaphore);
		LogThrottled("WARN", "metalgpu.clearPresent.next_drawable_nil", "nextDrawable returned nil");
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}
	if (drawable.texture == nil)
	{
		++context->drawableTextureNilCount;
		dispatch_semaphore_signal(inflightSemaphore);
		LogThrottled("WARN", "metalgpu.clearPresent.drawable_texture_nil", "Drawable texture was nil");
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}
	const NSUInteger drawableWidth = drawable.texture.width;
	const NSUInteger drawableHeight = drawable.texture.height;

	id<MTLCommandBuffer> commandBuffer = [context->commandQueue commandBuffer];
	if (commandBuffer == nil)
	{
		++context->commandBufferNilCount;
		dispatch_semaphore_signal(inflightSemaphore);
		LogThrottled("WARN", "metalgpu.clearPresent.command_buffer_nil", "Failed to create command buffer");
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}

	MTLRenderPassDescriptor *renderPassDescriptor = [MTLRenderPassDescriptor renderPassDescriptor];
	if (renderPassDescriptor == nil)
	{
		++context->renderPassDescriptorNilCount;
		dispatch_semaphore_signal(inflightSemaphore);
		LogThrottled("WARN", "metalgpu.clearPresent.render_pass_descriptor_nil", "Failed to create render pass descriptor");
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}

	const bool hasPotentialUiPayload = (uiPixels != nullptr && uiWidth > 0 && uiHeight > 0);
	const bool hasValidUiPayload = hasPotentialUiPayload && ValidateUiPixelPayload(env, uiPixels, uiWidth, uiHeight);
	const bool hasPotentialScenePayload = (sceneVertices != nullptr && sceneVertexCount > 0);
	const bool hasPotentialSceneCameraPayload = (sceneCameraParams != nullptr);
	const bool hasValidScenePayload = hasPotentialScenePayload && ValidateSceneVertexPayload(env, sceneVertices, sceneVertexCount);
	const bool hasValidSceneCameraPayload = hasPotentialScenePayload && ValidateSceneCameraPayload(env, sceneCameraParams);
	const bool hasPotentialSceneTexturePayload = (sceneTextureAtlasPixels != nullptr && sceneTextureSliceCount > 0);
	const bool hasValidSceneTexturePayload = hasPotentialSceneTexturePayload &&
		ValidateSceneTextureAtlasPayload(env, sceneTextureAtlasPixels, sceneTextureSliceCount);
	if (hasPotentialUiPayload && !hasValidUiPayload)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_ui_payload",
			"Skipping UI blit due to invalid pixel payload (width=%d height=%d)", uiWidth, uiHeight);
		++context->invalidUiPayloadCount;
	}
	if (hasPotentialScenePayload && !hasValidScenePayload)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_scene_payload",
			"Skipping terrain scene draw due to invalid vertex payload (vertexCount=%d)", sceneVertexCount);
	}
	if (hasPotentialScenePayload && !hasValidSceneCameraPayload)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_scene_camera_payload",
			"Skipping terrain scene draw due to missing/invalid camera payload (hasPayload=%d)",
			hasPotentialSceneCameraPayload ? 1 : 0);
	}
	if (hasPotentialSceneTexturePayload && !hasValidSceneTexturePayload)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.invalid_scene_texture_payload",
			"Scene texture atlas payload invalid (slices=%d); falling back to white terrain texture",
			(int) sceneTextureSliceCount);
	}

	const bool hardwareRayTracingRequested = (nativeHardwareRayTracingEnabled == JNI_TRUE);
	bool sceneVerticesUploadedForFrame = false;
	bool hardwareRayTracingReady = false;
	const bool hardwareRayTracingHardFailure =
		context->sceneRayTracingPipelineFailureLogged || context->sceneRayTracingBuildFailureLogged;
	if (hardwareRayTracingRequested && hasValidScenePayload && !hardwareRayTracingHardFailure)
	{
		const bool hardwareRayTracingSupported = SupportsHardwareRayTracing(context);
		const bool hardwareRayTracingPipelineReady = hardwareRayTracingSupported
			&& EnsureSceneHardwareRayTracingPipeline(context);
		if (hardwareRayTracingPipelineReady)
		{
			sceneVerticesUploadedForFrame = UploadSceneTerrainVertexData(context, env, sceneVertices, sceneVertexCount);
			const bool builtAccelerationStructure = sceneVerticesUploadedForFrame
				&& BuildSceneHardwareRayTracingAccelerationStructure(context, commandBuffer, sceneVertexCount);
			hardwareRayTracingReady = sceneVerticesUploadedForFrame && builtAccelerationStructure;
			if (!hardwareRayTracingReady)
			{
				LogThrottled("WARN", "metalgpu.scene_rt.prepare_failed",
					"Hardware ray tracing scene preparation failed; falling back to raster scene path");
			}
		}
		else if (hardwareRayTracingSupported)
		{
			LogThrottled("WARN", "metalgpu.scene_rt.pipeline_unavailable",
				"Hardware ray tracing pipeline unavailable; falling back to raster scene path");
		}
	}
	else if (hardwareRayTracingRequested && hasValidScenePayload && hardwareRayTracingHardFailure)
	{
		LogThrottled("WARN", "metalgpu.scene_rt.disabled_after_failure",
			"Hardware ray tracing disabled after native RT failure; using raster fallback");
	}

	const bool stagedCooldownActive = (hasValidUiPayload && context->stagedCooldownFramesRemaining > 0);
	if (stagedCooldownActive)
	{
		--context->stagedCooldownFramesRemaining;
	}

	const bool shouldAttemptStagedUpload = (useStagedUiUpload == JNI_TRUE) && hasValidUiPayload && !stagedCooldownActive;
	bool usedStagedUpload = false;
	bool usedStagedUiPath = false;
	bool stagedUploadSucceeded = false;
	bool stagedUploadFailedThisFrame = false;
	bool stagedDrawFailedThisFrame = false;
	bool stagedPathSucceeded = false;
	uint64_t stagedUploadNanos = 0;

	if (shouldAttemptStagedUpload)
	{
		++context->stagedAttemptCount;
		usedStagedUiPath = true;
		const uint64_t stagedUploadStartNanos = NowNanos();
		usedStagedUpload = UploadUiToTextureWithStaging(context, env, uiPixels, uiWidth, uiHeight, commandBuffer);
		if (usedStagedUpload)
		{
			stagedUploadNanos = NowNanos() - stagedUploadStartNanos;
			stagedUploadSucceeded = true;
			++context->stagedUploadSuccessCount;
			LogThrottled("INFO", "metalgpu.ui.path.staged", "Using staged UI upload path (triple-buffered staging + blit)");
		}
		else
		{
			++context->stagedUploadFailCount;
			stagedUploadFailedThisFrame = true;
			LogThrottled("WARN", "metalgpu.ui.path.fallback_staged_to_replace",
				"Staged UI upload failed, falling back to replaceRegion this frame");
		}
	}

	MTLRenderPassColorAttachmentDescriptor *colorAttachment = renderPassDescriptor.colorAttachments[0];
	colorAttachment.texture = drawable.texture;
	colorAttachment.loadAction = MTLLoadActionClear;
	colorAttachment.storeAction = MTLStoreActionStore;
	const bool drawSceneTriangle = (sceneTestTriangleEnabled == JNI_TRUE);
	const bool drawSceneHardwareRayTracing = hardwareRayTracingReady;
	const bool drawSceneTerrain = hasValidScenePayload && hasValidSceneCameraPayload && !drawSceneHardwareRayTracing;
	const bool drawUi = hasValidUiPayload;
	jint drawTextureSliceCount = hasValidSceneTexturePayload ? sceneTextureSliceCount : 1;
	jintArray drawTextureAtlasPixels = hasValidSceneTexturePayload ? sceneTextureAtlasPixels : nullptr;
	jint drawTextureAtlasVersion = hasValidSceneTexturePayload ? sceneTextureAtlasVersion : 0;
	bool terrainTexturePrepared = true;
	if (drawSceneTerrain)
	{
		terrainTexturePrepared = PrepareSceneTerrainTextureAtlas(context, env, commandBuffer, drawTextureAtlasPixels,
			drawTextureSliceCount, drawTextureAtlasVersion, &drawTextureSliceCount);
		if (!terrainTexturePrepared)
		{
			LogThrottled("WARN", "metalgpu.scene_terrain.texture_prepare_failed",
				"Scene terrain texture atlas preparation failed; falling back to terrain diagnostics");
		}
	}
	const bool forceClear = (forceClearOverlayColor == JNI_TRUE);
	const bool depthTestEnabled = (nativeDepthTestEnabled == JNI_TRUE);
	const bool alphaPassEnabled = (nativeAlphaPassEnabled == JNI_TRUE);
	const bool keyBlackCompositeEnabled = (nativeUiKeyBlackCompositeEnabled == JNI_TRUE);
	colorAttachment.clearColor = (!forceClear && !drawSceneTriangle && !drawSceneTerrain && !drawSceneHardwareRayTracing && !drawUi)
		? MTLClearColorMake(0.0, 0.0, 0.0, 0.0)
		: OverlayColorToClearColor(overlayColor);
	bool depthEnabled = false;
	if (drawSceneTerrain && depthTestEnabled && EnsureSceneDepthResources(context, drawableWidth, drawableHeight))
	{
		MTLRenderPassDepthAttachmentDescriptor *depthAttachment = renderPassDescriptor.depthAttachment;
		depthAttachment.texture = context->sceneDepthTexture;
		depthAttachment.clearDepth = 0.0;
		depthAttachment.loadAction = MTLLoadActionClear;
		depthAttachment.storeAction = MTLStoreActionDontCare;
		depthEnabled = true;
		LogThrottled("INFO", "metalgpu.scene.depth_enabled",
			"Scene depth testing enabled (%lux%lu)", (unsigned long) drawableWidth, (unsigned long) drawableHeight);
	}

	id<MTLRenderCommandEncoder> encoder = [commandBuffer renderCommandEncoderWithDescriptor:renderPassDescriptor];
	if (encoder == nil)
	{
		++context->encoderNilCount;
		dispatch_semaphore_signal(inflightSemaphore);
		LogThrottled("WARN", "metalgpu.clearPresent.encoder_nil", "Failed to create render command encoder");
		UpdateNativeTimingMetrics(context, 0, 0, 0, 0);
		return;
	}

	const double viewportWidth = drawableWidth > 0 ? (double) drawableWidth : 1.0;
	const double viewportHeight = drawableHeight > 0 ? (double) drawableHeight : 1.0;
	MTLViewport viewport = {0.0, 0.0, viewportWidth, viewportHeight, 0.0, 1.0};
	[encoder setViewport:viewport];
	if (drawableWidth == 0 || drawableHeight == 0)
	{
		LogThrottled("WARN", "metalgpu.clearPresent.zero_drawable_size",
			"Drawable size was zero (w=%lu h=%lu); using safe viewport 1x1 fallback",
			(unsigned long) drawableWidth, (unsigned long) drawableHeight);
	}

	const bool hasSceneWork = drawSceneTriangle || drawSceneTerrain || drawSceneHardwareRayTracing;
	uint64_t sceneStartNanos = 0;
	if (hasSceneWork)
	{
		sceneStartNanos = NowNanos();
	}

	if (drawSceneTriangle)
	{
		++context->sceneTriangleAttemptCount;
		SceneTriangleFailureKind failureKind = kSceneTriangleFailureNone;
		if (!RenderSceneTestTrianglePass(context, encoder, &failureKind))
		{
			++context->sceneTriangleFailCount;
			if (failureKind == kSceneTriangleFailurePipelineInit)
			{
				LogThrottled("WARN", "metalgpu.scene_test_triangle.pipeline_failed",
					"Scene test triangle pipeline init failed; skipping draw this frame");
			}
			else
			{
				LogThrottled("WARN", "metalgpu.scene_test_triangle.draw_failed",
					"Scene test triangle draw-stage failed or unavailable");
			}
		}
		else
		{
			++context->sceneTriangleSuccessCount;
		}
	}

	if (drawSceneTerrain)
	{
		++context->sceneTerrainAttemptCount;
		jint drawTextureSliceCount = hasValidSceneTexturePayload ? sceneTextureSliceCount : 1;
		jintArray drawTextureAtlasPixels = hasValidSceneTexturePayload ? sceneTextureAtlasPixels : nullptr;
		jint drawTextureAtlasVersion = hasValidSceneTexturePayload ? sceneTextureAtlasVersion : 0;
		const bool opaquePassSucceeded = RenderSceneTerrainPass(context, env, sceneCameraParams,
			sceneVertices, sceneVertexCount,
			drawTextureSliceCount, terrainTexturePrepared, depthEnabled, false, true,
			!sceneVerticesUploadedForFrame, encoder);
		bool alphaPassSucceeded = true;
		if (opaquePassSucceeded && alphaPassEnabled)
		{
			alphaPassSucceeded = RenderSceneTerrainPass(context, env, sceneCameraParams,
				sceneVertices, sceneVertexCount,
				drawTextureSliceCount, terrainTexturePrepared, depthEnabled, true, true, false, encoder);
		}
		if (opaquePassSucceeded)
		{
			++context->sceneTerrainSuccessCount;
			if (alphaPassEnabled && !alphaPassSucceeded)
			{
				LogThrottled("WARN", "metalgpu.scene_terrain.alpha_pass_failed",
					"Scene alpha pass failed; continuing with opaque scene output");
			}
			if (IsSceneDebugTriangleOverlayEnabled())
			{
				SceneTriangleFailureKind overlayFailure = kSceneTriangleFailureNone;
				++context->sceneTriangleAttemptCount;
				if (RenderSceneTestTrianglePass(context, encoder, &overlayFailure))
				{
					++context->sceneTriangleSuccessCount;
					LogThrottled("INFO", "metalgpu.scene_terrain.debug_triangle",
						"Rendered scene debug triangle overlay on top of terrain");
				}
				else
				{
					++context->sceneTriangleFailCount;
					LogThrottled("WARN", "metalgpu.scene_terrain.debug_triangle_failed",
						"Failed to render scene debug triangle overlay");
				}
			}
		}
		else
		{
			++context->sceneTerrainFailCount;
			LogThrottled("WARN", "metalgpu.scene_terrain.draw_failed",
				"Scene terrain draw failed; frame will continue with remaining passes");
			if (!drawUi)
			{
				SceneTriangleFailureKind fallbackFailure = kSceneTriangleFailureNone;
				++context->sceneTriangleAttemptCount;
				if (RenderSceneTestTrianglePass(context, encoder, &fallbackFailure))
				{
					++context->sceneTriangleSuccessCount;
					LogThrottled("INFO", "metalgpu.scene_terrain.fallback_triangle",
						"Rendered scene test triangle fallback after terrain draw failure");
				}
				else
				{
					++context->sceneTriangleFailCount;
					LogThrottled("WARN", "metalgpu.scene_terrain.fallback_triangle_failed",
						"Scene terrain fallback triangle also failed");
				}
			}
		}
	}

	if (drawSceneHardwareRayTracing)
	{
		++context->sceneRayTracingAttemptCount;
		if (RenderSceneHardwareRayTracingPass(context, encoder, colorAttachment.clearColor))
		{
			++context->sceneRayTracingSuccessCount;
		}
		else
		{
			++context->sceneRayTracingFailCount;
			LogThrottled("WARN", "metalgpu.scene_rt.draw_failed",
				"Hardware ray tracing scene draw failed; frame will continue with remaining passes");
			if (!drawUi)
			{
				SceneTriangleFailureKind fallbackFailure = kSceneTriangleFailureNone;
				++context->sceneTriangleAttemptCount;
				if (RenderSceneTestTrianglePass(context, encoder, &fallbackFailure))
				{
					++context->sceneTriangleSuccessCount;
					LogThrottled("INFO", "metalgpu.scene_rt.fallback_triangle",
						"Rendered scene test triangle fallback after hardware ray tracing failure");
				}
				else
				{
					++context->sceneTriangleFailCount;
					LogThrottled("WARN", "metalgpu.scene_rt.fallback_triangle_failed",
						"Hardware ray tracing fallback triangle also failed");
				}
			}
		}
	}

	if (hasSceneWork)
	{
		sceneNanos = NowNanos() - sceneStartNanos;
	}

	if (hasValidUiPayload)
	{
		const bool keyBlackTransparentUi = (drawSceneTerrain || drawSceneHardwareRayTracing) && keyBlackCompositeEnabled;
		if (keyBlackTransparentUi)
		{
			LogThrottled("INFO", "metalgpu.ui.composite.key_black",
				"Using key-black UI composition over native scene");
		}
		if (usedStagedUiPath && stagedUploadSucceeded)
		{
			uiUploadNanos += stagedUploadNanos;
			const uint64_t uiDrawStartNanos = NowNanos();
			if (RenderUiPassFromTexture(context, overlayColor, keyBlackTransparentUi, encoder))
			{
				++context->stagedDrawSuccessCount;
				stagedPathSucceeded = true;
				uiDrawNanos += NowNanos() - uiDrawStartNanos;
				LogThrottled("INFO", "metalgpu.ui.path.staged_draw", "Rendered UI from staged upload texture");
			}
			else
			{
				++context->stagedDrawFailCount;
				stagedDrawFailedThisFrame = true;
				LogThrottled("WARN", "metalgpu.ui.path.staged_draw_failed",
					"Staged upload draw failed, falling back to replaceRegion this frame");
			}
		}

		if (!usedStagedUiPath || !stagedPathSucceeded)
		{
			uint64_t replaceUploadNanos = 0;
			uint64_t replaceDrawNanos = 0;
			if (RenderUiPassWithReplace(context, env, uiPixels, uiWidth, uiHeight, overlayColor,
				keyBlackTransparentUi, encoder, &replaceUploadNanos, &replaceDrawNanos))
			{
				++context->replaceDrawSuccessCount;
				uiUploadNanos += replaceUploadNanos;
				uiDrawNanos += replaceDrawNanos;
				if (stagedCooldownActive)
				{
					LogThrottled("INFO", "metalgpu.ui.path.replace_after_staged_cooldown",
						"Using replaceRegion UI upload path while staged cooldown active (%u frames left)",
						context->stagedCooldownFramesRemaining);
				}
				else if (stagedUploadFailedThisFrame || stagedDrawFailedThisFrame)
				{
					LogThrottled("INFO", "metalgpu.ui.path.replace_after_staged_fail",
						"Recovered UI draw via replaceRegion fallback");
				}
					else
					{
						LogThrottled("INFO", "metalgpu.ui.path.replace", "Using replaceRegion UI upload path");
					}
				}
				else
				{
					++context->replaceDrawFailCount;
					++context->clearOnlyFrameCount;
					LogThrottled("WARN", "metalgpu.ui.path.replace_after_staged_draw_fail_failed",
						"replaceRegion UI upload failed; clear-only fallback");
				}
			}
		}
	else
	{
		++context->clearOnlyFrameCount;
	}

	if (shouldAttemptStagedUpload)
	{
		const bool stagedPathFailedThisFrame = stagedUploadFailedThisFrame || stagedDrawFailedThisFrame;
		if (stagedPathSucceeded)
		{
			context->consecutiveStagedFailures = 0;
		}
		else if (stagedPathFailedThisFrame)
		{
			++context->consecutiveStagedFailures;
			if (context->consecutiveStagedFailures >= 10)
			{
				context->stagedCooldownFramesRemaining = 300;
				context->consecutiveStagedFailures = 0;
				LogThrottled("WARN", "metalgpu.ui.path.staged_cooldown",
					"Staged UI upload path entered cooldown (%u frames) after repeated failures",
					context->stagedCooldownFramesRemaining);
			}
		}

	}

	dispatch_retain(inflightSemaphore);
	[commandBuffer addCompletedHandler:^(id<MTLCommandBuffer> _Nonnull completedBuffer)
	{
		MTLCommandBufferStatus status = completedBuffer.status;
		if (status != MTLCommandBufferStatusCompleted)
		{
			NSString *errorText = completedBuffer.error.localizedDescription;
			const char *localizedError = (errorText != nil && errorText.UTF8String != NULL)
				? [errorText UTF8String]
				: "unknown";
			LogThrottled("WARN", "metalgpu.command_buffer.non_completed",
				"Command buffer completed with non-completed/error status=%ld (%s), error=%s",
				static_cast<long>(status),
				CommandBufferStatusToString(status),
				localizedError);
		}
		dispatch_semaphore_signal(inflightSemaphore);
		dispatch_release(inflightSemaphore);
	}];

	[encoder endEncoding];

	const uint64_t frameNanos = NowNanos() - frameStartNanos;
	UpdateNativeTimingMetrics(context, frameNanos, sceneNanos, uiUploadNanos, uiDrawNanos);
	[commandBuffer presentDrawable:drawable];
	[commandBuffer commit];
	UpdatePresentTimingMetrics(context);
	SignalSurfaceLayerContentsChanged(context);
}

extern "C" JNIEXPORT void JNICALL Java_com_marcusfranz_metalgpu_backend_metal_MetalBridge_destroy
  (JNIEnv *env, jclass cls, jlong backendHandle)
{
	(void) cls;

	if (backendHandle == 0)
	{
		return;
	}

	MetalContext *context = (MetalContext *) (uintptr_t) backendHandle;
	{
		std::lock_guard<std::mutex> lock(gContextLock);
		auto it = gLiveContexts.find(context);
		if (it == gLiveContexts.end())
		{
			return;
		}
		gLiveContexts.erase(it);

		DestroyMetalContext(env, context);
	}

	LogLine("INFO", "Destroy complete for backend handle");
}
