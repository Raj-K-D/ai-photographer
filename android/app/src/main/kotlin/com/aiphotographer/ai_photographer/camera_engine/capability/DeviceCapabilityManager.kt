package com.aiphotographer.ai_photographer.camera_engine.capability

import android.app.ActivityManager
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.ExperimentalZeroShutterLag
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraHardwareLevel
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * Layer 2 hardware & runtime capability probe across CPU, GPU/GLES, FBO formats,
 * texture limits, memory, AI/GPU metrics, Camera2/CameraX, and thermal headroom.
 */
object DeviceCapabilityManager {

    private const val TAG = "DeviceCapabilityMgr"
    private const val MIN_ADVANCED_RAM_MB = 5600L

    private val cachedCpu = AtomicReference<CpuCapabilitySnapshot?>(null)
    private val cachedGpu = AtomicReference<GpuCapabilitySnapshot?>(null)
    private val latestPerf = AtomicReference(PerformanceBenchmarkSnapshot())

    fun readCpuCapabilities(): CpuCapabilitySnapshot {
        cachedCpu.get()?.let { return it }
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val abis = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
        val maxFreq = (0 until cores.coerceAtMost(16)).maxOfOrNull { idx ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$idx/cpufreq/cpuinfo_max_freq")
                    .takeIf { it.canRead() }?.readText()?.trim()?.toLongOrNull() ?: 0L
            }.getOrDefault(0L)
        } ?: 0L
        return CpuCapabilitySnapshot(
            availableCores = cores,
            maxFreqKhz = maxFreq,
            is64Bit = abis.any { it.contains("64") },
            supportedAbis = abis,
        ).also { cachedCpu.compareAndSet(null, it) }
    }

    fun readMemoryCapabilities(context: Context): MemoryCapabilitySnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        val rt = Runtime.getRuntime()
        val heapRatio = ((rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L).toFloat() /
            rt.maxMemory().coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        if (am == null) return MemoryCapabilitySnapshot(heapUsedRatio = heapRatio)
        am.getMemoryInfo(info)
        return MemoryCapabilitySnapshot(
            totalRamMb = (info.totalMem / (1024L * 1024L)).coerceAtLeast(512L),
            availableRamMb = (info.availMem / (1024L * 1024L)).coerceAtLeast(0L),
            lowMemoryThresholdMb = (info.threshold / (1024L * 1024L)).coerceAtLeast(0L),
            isLowRamDevice = am.isLowRamDevice,
            isLowMemoryActive = info.lowMemory,
            heapUsedRatio = heapRatio,
        )
    }

    fun readCurrentThermalTier(context: Context): BridgeThermalTier {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return BridgeThermalTier.NOMINAL
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return BridgeThermalTier.NOMINAL
        return mapThermalStatus(runCatching { pm.currentThermalStatus }.getOrDefault(PowerManager.THERMAL_STATUS_NONE))
    }

    fun mapThermalStatus(status: Int): BridgeThermalTier = when {
        status >= PowerManager.THERMAL_STATUS_CRITICAL -> BridgeThermalTier.CRITICAL
        status >= PowerManager.THERMAL_STATUS_SEVERE -> BridgeThermalTier.SEVERE
        status >= PowerManager.THERMAL_STATUS_MODERATE -> BridgeThermalTier.MODERATE
        else -> BridgeThermalTier.NOMINAL
    }

    fun mapHardwareLevel(hwLevel: Int?): BridgeCameraHardwareLevel = when (hwLevel) {
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> BridgeCameraHardwareLevel.LEGACY
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> BridgeCameraHardwareLevel.LIMITED
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> BridgeCameraHardwareLevel.FULL
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> BridgeCameraHardwareLevel.LEVEL3
        CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> BridgeCameraHardwareLevel.EXTERNAL
        else -> BridgeCameraHardwareLevel.UNKNOWN
    }

    fun probeOrGetGpuCapabilities(): GpuCapabilitySnapshot {
        cachedGpu.get()?.let { return it }
        val probed = runCatching { probeGpuOnTempEgl() }.getOrElse {
            Log.w(TAG, "GPU temp EGL probe fallback: ${it.message}")
            null
        }
        if (probed != null) cachedGpu.compareAndSet(null, probed)
        val result = cachedGpu.get() ?: GpuCapabilitySnapshot()
        Log.i(
            TAG,
            "GPU_PROBE renderer=${result.renderer} gles=${result.glesMajor}.${result.glesMinor} " +
                "maxTex=${result.maxTextureSize} maxRb=${result.maxRenderbufferSize} " +
                "rgba16fFbo=${result.supportsRgba16fFbo} rgba16fFilter=${result.supportsRgba16fLinearFilter}",
        )
        return result
    }

    fun probeCurrentEglGpuCapabilities(): GpuCapabilitySnapshot {
        val majorArr = IntArray(1)
        val minorArr = IntArray(1)
        val maxTexArr = IntArray(1)
        val maxRbArr = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAJOR_VERSION, majorArr, 0)
        GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION, minorArr, 0)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
        GLES30.glGetIntegerv(GLES30.GL_MAX_RENDERBUFFER_SIZE, maxRbArr, 0)
        val glesMajor = majorArr[0].takeIf { it in 2..4 } ?: 3
        val ext = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty()
        val rgba16f = verifyRgba16fRenderable()
        val linear = glesMajor >= 3 || ext.contains("GL_OES_texture_half_float_linear") || ext.contains("GL_OES_texture_float_linear")
        return GpuCapabilitySnapshot(
            renderer = GLES30.glGetString(GLES30.GL_RENDERER) ?: "unknown",
            vendor = GLES30.glGetString(GLES30.GL_VENDOR) ?: "unknown",
            glesMajor = glesMajor,
            glesMinor = minorArr[0].coerceAtLeast(0),
            maxTextureSize = maxTexArr[0].coerceAtLeast(2048),
            maxRenderbufferSize = maxRbArr[0].coerceAtLeast(2048),
            supportsRgba16fFbo = rgba16f,
            supportsRgba16fLinearFilter = rgba16f && linear,
            supportsColorBufferFloat = ext.contains("GL_EXT_color_buffer_float"),
            supportsColorBufferHalfFloat = ext.contains("GL_EXT_color_buffer_half_float"),
            measuredFrameTimeMs = cachedGpu.get()?.measuredFrameTimeMs ?: 0.0,
        ).also { cachedGpu.set(it) }
    }

    fun verifyRgba16fRenderable(): Boolean {
        val tex = IntArray(1)
        val fbo = IntArray(1)
        return try {
            GLES30.glGenTextures(1, tex, 0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, 16, 16, 0, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            GLES30.glGenFramebuffers(1, fbo, 0)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0)
            val ok = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE &&
                GLES30.glGetError() == GLES30.GL_NO_ERROR
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            ok
        } catch (_: Throwable) {
            false
        } finally {
            if (fbo[0] != 0) GLES30.glDeleteFramebuffers(1, fbo, 0)
            if (tex[0] != 0) GLES30.glDeleteTextures(1, tex, 0)
        }
    }

    fun recordLiveGpuFrameTimeMs(frameTimeMs: Double) {
        if (!frameTimeMs.isFinite() || frameTimeMs <= 0.0) return
        cachedGpu.updateAndGet { prev ->
            prev?.copy(measuredFrameTimeMs = ema(prev.measuredFrameTimeMs, frameTimeMs))
        }
        latestPerf.updateAndGet { prev ->
            prev.copy(measuredGpuFrameMs = ema(prev.measuredGpuFrameMs, frameTimeMs))
        }
    }

    fun recordLivePerformanceMetrics(previewFps: Double, aiLatencyMs: Double, gpuFrameMs: Double = 0.0) {
        latestPerf.updateAndGet { prev ->
            prev.copy(
                measuredPreviewFps = previewFps.takeIf { it.isFinite() && it > 0.0 } ?: prev.measuredPreviewFps,
                measuredAiLatencyMs = aiLatencyMs.takeIf { it.isFinite() && it > 0.0 } ?: prev.measuredAiLatencyMs,
                measuredGpuFrameMs = gpuFrameMs.takeIf { it.isFinite() && it > 0.0 } ?: prev.measuredGpuFrameMs,
            )
        }
    }

    fun recordLut32BenchmarkResult(passed: Boolean, frameLatencyMs: Double = 0.0) {
        latestPerf.updateAndGet { prev ->
            prev.copy(
                lut32BenchmarkPassed = passed,
                measuredGpuFrameMs = frameLatencyMs.takeIf { it.isFinite() && it > 0.0 } ?: prev.measuredGpuFrameMs,
            )
        }
    }

    fun currentPerformanceSnapshot(): PerformanceBenchmarkSnapshot = latestPerf.get()

    @OptIn(ExperimentalZeroShutterLag::class, ExperimentalCamera2Interop::class)
    fun extractCameraHardwareCapabilities(
        cameraInfo: CameraInfo,
        supportsConcurrentAnalysis: Boolean = true,
        supportsHdrExtension: Boolean = false,
    ): CameraHardwareCapabilitySnapshot {
        val c2 = runCatching { Camera2CameraInfo.from(cameraInfo) }.getOrNull()
        val hwInt = runCatching { c2?.getCameraCharacteristic(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) }.getOrNull()
        val caps = runCatching { c2?.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) }.getOrNull()
        val supportsOis = runCatching {
            c2?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
        }.getOrDefault(false)
        val exp = cameraInfo.exposureState
        val range = exp.exposureCompensationRange
        val step = exp.exposureCompensationStep.toDouble()
        val evOk = range.upper > range.lower && step > 0.0
        return CameraHardwareCapabilitySnapshot(
            hardwareLevel = mapHardwareLevel(hwInt),
            supportsRawSensor = caps?.any { it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW } == true,
            isZslSupported = runCatching { cameraInfo.isZslSupported }.getOrDefault(false),
            supportsOis = supportsOis,
            hasFlashUnit = runCatching { cameraInfo.hasFlashUnit() }.getOrDefault(false),
            supportsExposureComp = evOk,
            minEvStops = if (evOk) range.lower * step else 0.0,
            maxEvStops = if (evOk) range.upper * step else 0.0,
            evStep = step,
            supportsConcurrentAnalysis = supportsConcurrentAnalysis,
            supportsHdrExtension = supportsHdrExtension,
        )
    }

    fun deriveFeatureFlags(
        cpu: CpuCapabilitySnapshot,
        gpu: GpuCapabilitySnapshot,
        memory: MemoryCapabilitySnapshot,
        camera: CameraHardwareCapabilitySnapshot,
        performance: PerformanceBenchmarkSnapshot,
        thermalTier: BridgeThermalTier,
    ): FeatureCapabilityFlags {
        val healthyMem = !memory.isLowRamDevice && memory.totalRamMb >= MIN_ADVANCED_RAM_MB && !memory.isLowMemoryActive
        val gles3 = gpu.glesMajor >= 3
        val thermalSafe = thermalTier != BridgeThermalTier.SEVERE && thermalTier != BridgeThermalTier.CRITICAL
        val rgba16f = gles3 && gpu.supportsRgba16fFbo
        val enhancedSeg = healthyMem && cpu.availableCores >= 6 && thermalSafe
        return FeatureCapabilityFlags(
            supportsRgba16fFbo = rgba16f,
            supportsRgba16fLinearFilter = rgba16f && gpu.supportsRgba16fLinearFilter,
            supports32CubeLut = gles3 && gpu.maxTextureSize >= 4096 && healthyMem && performance.lut32BenchmarkPassed,
            supportsAdaptiveLiveBloom = gles3 && gpu.maxTextureSize >= 4096 && healthyMem && thermalSafe,
            supportsCaptureBloom = gles3 && gpu.maxTextureSize >= 2048,
            supportsEnhancedSegmentation = enhancedSeg,
            supportsPortraitRefinement = enhancedSeg && gpu.maxTextureSize >= 4096,
            supportsAdvancedHdr = camera.supportsExposureComp && camera.minEvStops <= -1.5 && !memory.isLowRamDevice &&
                (camera.isZslSupported || camera.supportsRawSensor || camera.supportsHdrExtension),
            supportsHighCadenceAi = healthyMem && cpu.availableCores >= 6 && thermalSafe,
            supportsRawSensor = camera.supportsRawSensor,
            supportsZsl = camera.isZslSupported,
            supportsOis = camera.supportsOis,
            supportsConcurrentAnalysis = camera.supportsConcurrentAnalysis,
        )
    }

    fun collectSnapshot(
        context: Context,
        camera: CameraHardwareCapabilitySnapshot,
        thermalTier: BridgeThermalTier = readCurrentThermalTier(context),
        performanceOverride: PerformanceBenchmarkSnapshot? = null,
    ): DeviceCapabilitySnapshot {
        val cpu = readCpuCapabilities()
        val gpu = probeOrGetGpuCapabilities()
        val memory = readMemoryCapabilities(context)
        val perf = performanceOverride ?: latestPerf.get()
        val flags = deriveFeatureFlags(cpu, gpu, memory, camera, perf, thermalTier)
        return DeviceCapabilitySnapshot(cpu, gpu, memory, camera, perf, thermalTier, flags)
    }

    private fun ema(prev: Double, next: Double): Double = if (prev <= 0.0) next else (0.2 * next + 0.8 * prev)

    private fun probeGpuOnTempEgl(): GpuCapabilitySnapshot? {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        var pbuf: EGLSurface = EGL14.EGL_NO_SURFACE
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, ver, 0, ver, 1)) return null
            val cfgAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(display, cfgAttribs, 0, configs, 0, 1, count, 0) || count[0] <= 0) return null
            val cfg = configs[0] ?: return null
            ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            if (ctx == EGL14.EGL_NO_CONTEXT) return null
            pbuf = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE), 0)
            if (pbuf == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, pbuf, pbuf, ctx)) return null
            probeCurrentEglGpuCapabilities()
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (pbuf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx)
                EGL14.eglTerminate(display)
            }
        }
    }
}
