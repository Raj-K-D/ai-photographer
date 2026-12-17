package com.aiphotographer.ai_photographer.camera_engine.camera

import android.app.Activity
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DisplayOrientedMeteringPointFactory
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.aiphotographer.ai_photographer.camera_engine.ai.AiBrainCoordinator
import com.aiphotographer.ai_photographer.camera_engine.ai.DecisionEngine
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeCameraLifecycleState
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeHdrMode
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeLensDirection
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeMood
import com.aiphotographer.ai_photographer.camera_engine.bridge.BridgeThermalTier
import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraCapabilitiesDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraErrorDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraHostApi
import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraTelemetryApi
import com.aiphotographer.ai_photographer.camera_engine.bridge.CaptureEditDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.CaptureResultDto
import com.aiphotographer.ai_photographer.camera_engine.bridge.LookPreferencesDto
import com.aiphotographer.ai_photographer.camera_engine.capability.DeviceCapabilityManager
import com.aiphotographer.ai_photographer.camera_engine.capability.DeviceCapabilitySnapshot
import com.aiphotographer.ai_photographer.camera_engine.capability.DevicePerformanceTierSelector
import com.aiphotographer.ai_photographer.camera_engine.capability.HdrBackendTier
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfile
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingProfileFactory
import com.aiphotographer.ai_photographer.camera_engine.capability.ProcessingSystem
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimePerformanceManager
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeQualityMode
import com.aiphotographer.ai_photographer.camera_engine.capability.RuntimeTelemetrySample
import com.aiphotographer.ai_photographer.camera_engine.gpu.Gles3ShaderRenderer
import com.aiphotographer.ai_photographer.camera_engine.gpu.OffscreenCaptureProcessor
import com.aiphotographer.ai_photographer.camera_engine.gpu.ProcessingUniforms
import com.aiphotographer.ai_photographer.camera_engine.storage.PrivateOriginalStore
import io.flutter.view.TextureRegistry
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CameraSessionController(
    private val activity: Activity,
    private val textureRegistry: TextureRegistry,
    private val telemetryApi: CameraTelemetryApi,
) : CameraHostApi {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val aiCoordinator = AiBrainCoordinator()
    private val runtimePerformanceManager = RuntimePerformanceManager()
    private val cadenceTracker = FrameCadenceTracker()
    private val originalStore = PrivateOriginalStore(activity.filesDir)

    private var textureEntry: TextureRegistry.SurfaceTextureEntry? = null
    private var outputSurface: Surface? = null
    private var shaderRenderer: Gles3ShaderRenderer? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var previewUseCase: Preview? = null
    private var imageAnalysis: ImageAnalysis? = null

    @Volatile
    private var activeLens = BridgeLensDirection.BACK

    @Volatile
    private var activeSystem = ProcessingSystem.STANDARD

    @Volatile
    private var activeProfile: ProcessingProfile = ProcessingProfileFactory.createDefaultStandard()

    @Volatile
    private var lastSnapshot: DeviceCapabilitySnapshot? = null

    @Volatile
    private var currentThermalTier = DeviceCapabilityManager.readCurrentThermalTier(activity)

    @Volatile
    private var lookPrefs = LookPreferencesDto(
        mood = BridgeMood.AUTO,
        hdrMode = BridgeHdrMode.AUTO,
        portraitBokehOptIn = false,
        rawPreviewBypass = false,
    )

    @Volatile
    private var latestUniforms: ProcessingUniforms = ProcessingUniforms.DEFAULT_BALANCED

    @Volatile
    private var latestEffectiveMood: BridgeMood = BridgeMood.NATURAL

    @Volatile
    private var latestAfState: Int = CaptureResult.CONTROL_AF_STATE_INACTIVE

    @Volatile
    private var latestFocusDist: Float = -1.0f

    private var previewStreamSize: Size = Size(0, 0)
    private var lastUserFocusAtMs: Long = 0L
    private var lastFaceMeterAtMs: Long = 0L
    private var lastFaceCenter: Pair<Float, Float>? = null
    private var currentZoom = 1.0
    private var thermalListenerRegistered = false
    private val thermalListener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        PowerManager.OnThermalStatusChangedListener { status ->
            val mapped = DeviceCapabilityManager.mapThermalStatus(status)
            currentThermalTier = mapped
            evaluateThermalDegradation(mapped)
        }
    } else null

    override fun initialize(previewWidth: Long, previewHeight: Long, callback: (Result<Long>) -> Unit) {
        mainHandler.post {
            runCatching {
                emitLifecycle(BridgeCameraLifecycleState.INITIALIZING)
                val w = previewWidth.toInt().coerceIn(480, 1920)
                val h = previewHeight.toInt().coerceIn(480, 1920)
                if (textureEntry == null) {
                    val entry = textureRegistry.createSurfaceTexture()
                    entry.surfaceTexture().setDefaultBufferSize(w, h)
                    val surf = Surface(entry.surfaceTexture())
                    val renderer = Gles3ShaderRenderer(activity) { cadenceTracker.onPreviewFrame() }
                    renderer.attachOutputSurface(surf, w, h)
                    textureEntry = entry
                    outputSurface = surf
                    shaderRenderer = renderer
                }
                registerThermalListener()
                textureEntry!!.id()
            }.onSuccess { id ->
                callback(Result.success(id))
            }.onFailure { err ->
                emitLifecycle(BridgeCameraLifecycleState.ERROR)
                callback(Result.failure(err))
            }
        }
    }

    override fun bindCamera(lens: BridgeLensDirection, callback: (Result<CameraCapabilitiesDto>) -> Unit) {
        activeLens = lens
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                if (extensionsManager == null) {
                    runCatching {
                        extensionsManager = ExtensionsManager.getInstanceAsync(activity, provider).get(1, TimeUnit.SECONDS)
                    }
                }
                bindCameraOnMainThread(provider, lens)
            }.onSuccess { dto ->
                emitLifecycle(BridgeCameraLifecycleState.READY)
                callback(Result.success(dto))
            }.onFailure { err ->
                emitError("BIND_FAILED", err.message ?: "Camera bind failed", true)
                emitLifecycle(BridgeCameraLifecycleState.ERROR)
                callback(Result.failure(err))
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    override fun switchLens(lens: BridgeLensDirection, callback: (Result<CameraCapabilitiesDto>) -> Unit) {
        bindCamera(lens, callback)
    }

    override fun capturePhoto(callback: (Result<CaptureResultDto>) -> Unit) {
        val capture = imageCapture
        if (capture == null) {
            callback(Result.failure(IllegalStateException("Camera not bound")))
            return
        }
        emitLifecycle(BridgeCameraLifecycleState.CAPTURING)
        val snapshotProfile = activeProfile
        val capturedUniforms = latestUniforms.copy(bypass = if (lookPrefs.rawPreviewBypass) 1.0f else 0.0f)
        val capturedMood = latestEffectiveMood

        val afSettled = latestAfState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
            latestAfState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
        val cam = camera
        val display = currentDisplay()
        if (afSettled || cam == null || display == null) {
            executeTakePicture(capture, snapshotProfile, capturedUniforms, capturedMood, callback)
            return
        }

        // Wait briefly for AF convergence when moving from near to >2m subjects.
        var fired = false
        val target = aiCoordinator.lastPrimaryFaceCenter ?: (0.5f to 0.5f)
        val boxSize = if (aiCoordinator.lastPrimaryFaceCenter != null) 0.08f else 0.14f
        val pt = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, 1f, 1f)
            .createPoint(target.first, target.second, boxSize)
        val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF)
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        val afFuture = cam.cameraControl.startFocusAndMetering(action)
        val timeoutRunnable = Runnable {
            if (!fired) {
                fired = true
                executeTakePicture(capture, snapshotProfile, capturedUniforms, capturedMood, callback)
            }
        }
        mainHandler.postDelayed(timeoutRunnable, 900L)
        afFuture.addListener({
            mainHandler.removeCallbacks(timeoutRunnable)
            if (!fired) {
                fired = true
                executeTakePicture(capture, snapshotProfile, capturedUniforms, capturedMood, callback)
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    private fun executeTakePicture(
        capture: ImageCapture,
        snapshotProfile: ProcessingProfile,
        capturedUniforms: ProcessingUniforms,
        capturedMood: BridgeMood,
        callback: (Result<CaptureResultDto>) -> Unit,
    ) {
        val photoId = "IMG_${System.currentTimeMillis()}"
        val tempFile = File(activity.cacheDir, "$photoId.jpg")
        val opts = ImageCapture.OutputFileOptions.Builder(tempFile).build()
        capture.takePicture(
            opts,
            ioExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    runCatching {
                        val processed = OffscreenCaptureProcessor.processCapture(
                            context = activity,
                            store = originalStore,
                            tempCaptureFile = tempFile,
                            photoId = photoId,
                            uniforms = capturedUniforms,
                            mood = capturedMood,
                            profile = snapshotProfile,
                        )
                        tempFile.delete()
                        val hdrUsed = snapshotProfile.hdrTier != HdrBackendTier.OFF &&
                            lookPrefs.hdrMode == BridgeHdrMode.ON
                        CaptureResultDto(
                            photoId = processed.photoId,
                            processedPath = processed.processedPath,
                            originalPath = processed.originalPath,
                            width = processed.width.toLong(),
                            height = processed.height.toLong(),
                            hdrUsed = hdrUsed,
                            moodApplied = capturedMood,
                            systemUsed = snapshotProfile.system.toBridge(),
                            qualityModeUsed = snapshotProfile.qualityMode.toBridge(),
                        )
                    }.onSuccess { dto ->
                        mainHandler.post {
                            emitLifecycle(BridgeCameraLifecycleState.READY)
                            callback(Result.success(dto))
                        }
                    }.onFailure { err ->
                        tempFile.delete()
                        mainHandler.post {
                            emitLifecycle(BridgeCameraLifecycleState.READY)
                            callback(Result.failure(err))
                        }
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    tempFile.delete()
                    mainHandler.post {
                        emitError("CAPTURE_FAILED", exception.message ?: "Capture error", true)
                        emitLifecycle(BridgeCameraLifecycleState.READY)
                        callback(Result.failure(exception))
                    }
                }
            },
        )
    }

    override fun setZoom(ratio: Double) {
        val cam = camera ?: return
        val state = cam.cameraInfo.zoomState.value
        val minZ = state?.minZoomRatio?.toDouble() ?: 1.0
        val maxZ = state?.maxZoomRatio?.toDouble() ?: 4.0
        val clamped = ratio.coerceIn(minZ, maxZ)
        currentZoom = clamped
        mainHandler.post { cam.cameraControl.setZoomRatio(clamped.toFloat()) }
    }

    override fun setExposureBias(evStops: Double) {
        val cam = camera ?: return
        val exp = cam.cameraInfo.exposureState
        val step = exp.exposureCompensationStep.toDouble()
        if (step <= 0.0) return
        val idx = (evStops / step).toInt().coerceIn(exp.exposureCompensationRange.lower, exp.exposureCompensationRange.upper)
        mainHandler.post { cam.cameraControl.setExposureCompensationIndex(idx) }
    }

    override fun setFocusPoint(nx: Double, ny: Double) {
        val cam = camera ?: return
        val display = currentDisplay() ?: return
        lastUserFocusAtMs = SystemClock.elapsedRealtime()
        val factory = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, 1f, 1f)
        val pt = factory.createPoint(nx.toFloat().coerceIn(0f, 1f), ny.toFloat().coerceIn(0f, 1f))
        val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(5, TimeUnit.SECONDS)
            .build()
        mainHandler.post { cam.cameraControl.startFocusAndMetering(action) }
    }

    @Suppress("DEPRECATION")
    private fun currentDisplay(): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display else activity.windowManager.defaultDisplay

    override fun reprocessPhoto(edit: CaptureEditDto, callback: (Result<CaptureResultDto>) -> Unit) {
        val snapshotProfile = activeProfile
        ioExecutor.execute {
            runCatching {
                val meta = originalStore.loadMetadata(edit.photoId)
                val baseUniforms = meta?.baseUniforms ?: ProcessingUniforms.DEFAULT_BALANCED
                val overrideLut = if (edit.mood == BridgeMood.AUTO) null else DecisionEngine.lutIndexForMood(edit.mood)
                val edited = baseUniforms.withUserOffsets(
                    overrideLutIndex = overrideLut,
                    exposureOffset = edit.exposureOffset.toFloat(),
                    contrastOffset = edit.contrastOffset.toFloat(),
                    saturationOffset = edit.saturationOffset.toFloat(),
                    warmthOffset = edit.warmthOffset.toFloat(),
                )
                val res = OffscreenCaptureProcessor.reprocessFromOriginal(
                    context = activity,
                    store = originalStore,
                    photoId = edit.photoId,
                    editedUniforms = edited,
                    profile = snapshotProfile,
                )
                CaptureResultDto(
                    photoId = res.photoId,
                    processedPath = res.processedPath,
                    originalPath = res.originalPath,
                    width = res.width.toLong(),
                    height = res.height.toLong(),
                    hdrUsed = false,
                    moodApplied = edit.mood,
                    systemUsed = snapshotProfile.system.toBridge(),
                    qualityModeUsed = snapshotProfile.qualityMode.toBridge(),
                )
            }.onSuccess { dto ->
                mainHandler.post { callback(Result.success(dto)) }
            }.onFailure { err ->
                mainHandler.post { callback(Result.failure(err)) }
            }
        }
    }

    override fun setLookPreferences(prefs: LookPreferencesDto) {
        lookPrefs = prefs
        val updated = latestUniforms.copy(
            lutIndex = if (prefs.mood == BridgeMood.AUTO) latestUniforms.lutIndex else DecisionEngine.lutIndexForMood(prefs.mood),
            bypass = if (prefs.rawPreviewBypass) 1.0f else 0.0f,
        )
        latestUniforms = updated
        shaderRenderer?.setTargetUniforms(updated)
    }

    override fun disposeCamera(callback: (Result<Unit>) -> Unit) {
        mainHandler.post {
            runCatching {
                unregisterThermalListener()
                aiCoordinator.close()
                cameraProvider?.unbindAll()
                camera = null
                imageCapture = null
                imageAnalysis = null
                previewUseCase = null
                shaderRenderer?.release()
                shaderRenderer = null
                outputSurface?.release()
                outputSurface = null
                textureEntry?.release()
                textureEntry = null
                emitLifecycle(BridgeCameraLifecycleState.DISPOSED)
            }.onSuccess {
                callback(Result.success(Unit))
            }.onFailure { err ->
                callback(Result.failure(err))
            }
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bindCameraOnMainThread(provider: ProcessCameraProvider, lens: BridgeLensDirection): CameraCapabilitiesDto {
        val owner = activity as LifecycleOwner
        val selector = if (lens == BridgeLensDirection.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val renderer = requireNotNull(shaderRenderer) { "Renderer not initialized" }
        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(1440, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
        val captureSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(4624, 3468), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build()

        val previewBuilder = Preview.Builder().setResolutionSelector(previewSelector)
        val previewExt = Camera2Interop.Extender(previewBuilder)
        previewExt.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        previewExt.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
        previewExt.setSessionCaptureCallback(
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    result.get(CaptureResult.CONTROL_AF_STATE)?.let { latestAfState = it }
                    result.get(CaptureResult.LENS_FOCUS_DISTANCE)?.let { latestFocusDist = it }
                }
            },
        )
        val preview = previewBuilder.build().apply {
            setSurfaceProvider { req ->
                val res = req.resolution
                previewStreamSize = res
                val inputSurf = renderer.createCameraInputSurface(res.width, res.height)
                req.provideSurface(inputSurf, ContextCompat.getMainExecutor(activity)) {}
            }
        }

        val captureBuilder = ImageCapture.Builder()
            .setResolutionSelector(captureSelector)
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        val captureExt = Camera2Interop.Extender(captureBuilder)
        captureExt.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        captureExt.setCaptureRequestOption(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
        captureExt.setCaptureRequestOption(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
        val capture = captureBuilder.build()

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(960, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()

        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                val nowMs = SystemClock.elapsedRealtime()
                if (!aiCoordinator.shouldAnalyzeFrame(nowMs)) {
                    cadenceTracker.onFrameDropped()
                    return@setAnalyzer
                }
                val t0 = System.nanoTime()
                val decision = aiCoordinator.processFrame(
                    imageProxy = image,
                    isFrontCamera = (lens == BridgeLensDirection.FRONT),
                    prefs = lookPrefs,
                    nowMs = nowMs,
                )
                latestUniforms = decision.uniforms
                latestEffectiveMood = decision.effectiveMood
                renderer.setTargetUniforms(decision.uniforms)
                maybeMeterPrimaryFace(nowMs)
                val aiMs = (System.nanoTime() - t0) / 1_000_000.0
                val gpuMs = renderer.latestGpuFrameTimeMs()
                val mem = DeviceCapabilityManager.readMemoryCapabilities(activity)
                val metrics = cadenceTracker.onFrameAnalyzed(
                    latencyMs = aiMs,
                    gpuFrameMs = gpuMs,
                    availableRamMb = mem.availableRamMb,
                    thermalTier = currentThermalTier,
                    qualityMode = activeProfile.qualityMode,
                    nowMs = nowMs,
                )
                mainHandler.post { telemetryApi.onAiTelemetry(decision.toTelemetryDto()) {} }
                if (metrics != null) {
                    DeviceCapabilityManager.recordLivePerformanceMetrics(metrics.previewFps, aiMs, gpuMs)
                    lastSnapshot?.let { capSnap ->
                        val refreshedFlags = DeviceCapabilityManager.deriveFeatureFlags(
                            capSnap.cpu, capSnap.gpu.copy(measuredFrameTimeMs = gpuMs), mem, capSnap.camera,
                            DeviceCapabilityManager.currentPerformanceSnapshot(), currentThermalTier,
                        )
                        lastSnapshot = capSnap.copy(
                            gpu = capSnap.gpu.copy(measuredFrameTimeMs = gpuMs),
                            memory = mem,
                            performance = DeviceCapabilityManager.currentPerformanceSnapshot(),
                            thermalTier = currentThermalTier,
                            featureFlags = refreshedFlags,
                        )
                        val nextMode = runtimePerformanceManager.evaluate(
                            RuntimeTelemetrySample(
                                previewFps = metrics.previewFps,
                                gpuFrameLatencyMs = gpuMs,
                                aiLatencyMs = aiMs,
                                availableRamMb = mem.availableRamMb,
                                totalRamMb = mem.totalRamMb,
                                isLowMemoryActive = mem.isLowMemoryActive,
                                heapUsedRatio = mem.heapUsedRatio,
                                thermalTier = currentThermalTier,
                                timestampMs = nowMs,
                            ),
                        )
                        val nextProfile = ProcessingProfileFactory.create(activeSystem, nextMode, refreshedFlags)
                        if (nextProfile != activeProfile) {
                            Log.i(
                                TAG,
                                "RUNTIME_ADAPTATION system=${nextProfile.system.name} " +
                                    "mode=${activeProfile.qualityMode.name}->${nextProfile.qualityMode.name} " +
                                    "lut=${nextProfile.lutDimension}^3 rgba16f=${nextProfile.useRgba16f} " +
                                    "liveBloom=${nextProfile.liveBloomEnabled} hdr=${nextProfile.hdrTier.name}",
                            )
                            applyProfile(nextProfile)
                            lastSnapshot?.let { snap ->
                                mainHandler.post { telemetryApi.onCapabilitiesUpdated(buildCapabilitiesDto(snap)) {} }
                            }
                        }
                    }
                    Log.i(
                        TAG,
                        "METRICS previewFps=${"%.1f".format(metrics.previewFps)} analysisFps=${"%.1f".format(metrics.analysisFps)} " +
                            "previewRes=${previewStreamSize.width}x${previewStreamSize.height} afState=$latestAfState focusDist=${"%.2f".format(latestFocusDist)} " +
                            "aiMs=${"%.2f".format(aiMs)} gpuMs=${"%.2f".format(gpuMs)} " +
                            "mode=${activeProfile.qualityMode.name} thermal=${currentThermalTier.name} dropped=${metrics.framesDropped}",
                    )
                    mainHandler.post { telemetryApi.onPipelineMetrics(metrics) {} }
                }
            } finally {
                image.close()
            }
        }

        provider.unbindAll()
        val boundCam = try {
            val c = provider.bindToLifecycle(owner, selector, preview, capture, analysis)
            imageAnalysis = analysis
            c
        } catch (e: IllegalArgumentException) {
            analysis.clearAnalyzer()
            imageAnalysis = null
            emitError("ANALYSIS_UNSUPPORTED_STREAM", e.message ?: "Concurrent analysis unavailable", true)
            provider.bindToLifecycle(owner, selector, preview, capture)
        }

        camera = boundCam
        previewUseCase = preview
        imageCapture = capture

        val supportsHdrExt = runCatching { extensionsManager?.isExtensionAvailable(selector, ExtensionMode.HDR) == true }.getOrDefault(false)
        val camSnap = DeviceCapabilityManager.extractCameraHardwareCapabilities(
            cameraInfo = boundCam.cameraInfo,
            supportsConcurrentAnalysis = (imageAnalysis != null),
            supportsHdrExtension = supportsHdrExt,
        )
        val fullSnap = DeviceCapabilityManager.collectSnapshot(activity, camSnap, currentThermalTier)
        lastSnapshot = fullSnap
        val selection = DevicePerformanceTierSelector.evaluate(fullSnap)
        activeSystem = selection.system
        val initialMode = when (currentThermalTier) {
            BridgeThermalTier.SEVERE, BridgeThermalTier.CRITICAL -> RuntimeQualityMode.SAFE
            BridgeThermalTier.MODERATE -> RuntimeQualityMode.CONSERVATIVE
            else -> RuntimeQualityMode.FULL
        }
        runtimePerformanceManager.reset(initialMode)
        cadenceTracker.reset()
        val initialProfile = ProcessingProfileFactory.create(selection.system, initialMode, selection.featureFlags)
        applyProfile(initialProfile)

        Log.i(
            TAG,
            "CAPABILITY_AUDIT system=${selection.system.name} score=${selection.score} " +
                "reasons=${selection.reasons.joinToString(";")} " +
                "cpu=${fullSnap.cpu.availableCores}c/64bit=${fullSnap.cpu.is64Bit} " +
                "ram=${fullSnap.memory.availableRamMb}/${fullSnap.memory.totalRamMb}MB " +
                "gles=${fullSnap.gpu.glesMajor}.${fullSnap.gpu.glesMinor} maxTex=${fullSnap.gpu.maxTextureSize} " +
                "rgba16f=${selection.featureFlags.supportsRgba16fFbo} lut32=${selection.featureFlags.supports32CubeLut} " +
                "liveBloom=${initialProfile.liveBloomEnabled} seg=${initialProfile.segmentationTier.name} hdr=${initialProfile.hdrTier.name}",
        )
        val dto = buildCapabilitiesDto(fullSnap)
        Log.i(
            TAG,
            "BOUND lens=${lens.name} hw=${dto.hardwareLevel.name} system=${dto.processingSystem.name} " +
                "mode=${dto.qualityMode.name} raw=${dto.supportsRawSensor} zsl=${dto.isZslSupported} " +
                "analysis=${dto.supportsConcurrentAnalysis}",
        )
        mainHandler.post { telemetryApi.onCapabilitiesUpdated(dto) {} }
        return dto
    }

    private fun buildCapabilitiesDto(snap: DeviceCapabilitySnapshot): CameraCapabilitiesDto {
        val zoomState = camera?.cameraInfo?.zoomState?.value
        val f = snap.featureFlags
        val p = activeProfile
        val sel = DevicePerformanceTierSelector.evaluate(snap)
        val summary = "GLES ${snap.gpu.glesMajor}.${snap.gpu.glesMinor} · ${snap.memory.totalRamMb}MB · LUT ${p.lutDimension}³"
        return CameraCapabilitiesDto(
            lens = activeLens,
            hardwareLevel = snap.camera.hardwareLevel,
            processingSystem = p.system.toBridge(),
            qualityMode = p.qualityMode.toBridge(),
            score = sel.score.toLong(),
            minZoomRatio = zoomState?.minZoomRatio?.toDouble() ?: 1.0,
            maxZoomRatio = zoomState?.maxZoomRatio?.toDouble() ?: 4.0,
            minEvStops = snap.camera.minEvStops,
            maxEvStops = snap.camera.maxEvStops,
            evStep = snap.camera.evStep,
            supportsRawSensor = f.supportsRawSensor,
            isZslSupported = f.supportsZsl,
            supportsOis = f.supportsOis,
            supportsRgba16fFbo = f.supportsRgba16fFbo,
            supports32CubeLut = f.supports32CubeLut,
            supportsLiveBloom = p.liveBloomEnabled,
            supportsEnhancedSeg = f.supportsEnhancedSegmentation,
            supportsAdvancedHdr = f.supportsAdvancedHdr,
            supportsConcurrentAnalysis = f.supportsConcurrentAnalysis,
            featureSummary = summary,
        )
    }

    private fun evaluateThermalDegradation(tier: BridgeThermalTier) {
        val capSnap = lastSnapshot ?: return
        val mem = DeviceCapabilityManager.readMemoryCapabilities(activity)
        val perf = DeviceCapabilityManager.currentPerformanceSnapshot()
        val flags = DeviceCapabilityManager.deriveFeatureFlags(capSnap.cpu, capSnap.gpu, mem, capSnap.camera, perf, tier)
        val updatedSnap = capSnap.copy(memory = mem, performance = perf, thermalTier = tier, featureFlags = flags)
        lastSnapshot = updatedSnap
        val nextMode = runtimePerformanceManager.evaluate(
            RuntimeTelemetrySample(
                previewFps = perf.measuredPreviewFps,
                gpuFrameLatencyMs = perf.measuredGpuFrameMs,
                aiLatencyMs = perf.measuredAiLatencyMs,
                availableRamMb = mem.availableRamMb,
                totalRamMb = mem.totalRamMb,
                isLowMemoryActive = mem.isLowMemoryActive,
                heapUsedRatio = mem.heapUsedRatio,
                thermalTier = tier,
                timestampMs = SystemClock.elapsedRealtime(),
            ),
        )
        val nextProfile = ProcessingProfileFactory.create(activeSystem, nextMode, flags)
        if (nextProfile != activeProfile) {
            Log.i(TAG, "RUNTIME_ADAPTATION thermal=${tier.name} mode=${activeProfile.qualityMode.name}->${nextProfile.qualityMode.name}")
            applyProfile(nextProfile)
            mainHandler.post { telemetryApi.onCapabilitiesUpdated(buildCapabilitiesDto(updatedSnap)) {} }
        }
    }

    private fun maybeMeterPrimaryFace(nowMs: Long) {
        val face = aiCoordinator.lastPrimaryFaceCenter ?: return
        if ((nowMs - lastUserFocusAtMs) < 5000L || (nowMs - lastFaceMeterAtMs) < 2000L) return
        val movedEnough = lastFaceCenter?.let {
            kotlin.math.abs(it.first - face.first) > 0.10f || kotlin.math.abs(it.second - face.second) > 0.10f
        } ?: true
        if (!movedEnough) return
        val cam = camera ?: return
        val display = currentDisplay() ?: return
        lastFaceMeterAtMs = nowMs
        lastFaceCenter = face
        // Face-priority AE only — never pass FLAG_AF here so continuous autofocus is undisturbed.
        val pt = DisplayOrientedMeteringPointFactory(display, cam.cameraInfo, 1f, 1f)
            .createPoint(face.first, face.second, 0.08f)
        val action = FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(4, TimeUnit.SECONDS)
            .build()
        mainHandler.post { cam.cameraControl.startFocusAndMetering(action) }
    }

    private fun applyProfile(profile: ProcessingProfile) {
        activeProfile = profile
        aiCoordinator.updateProcessingProfile(profile)
        shaderRenderer?.updateProcessingProfile(profile)
        cadenceTracker.updateMaxTargetFps(profile.aiCadence.targetAnalysisFps)
    }

    private fun registerThermalListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !thermalListenerRegistered) {
            val pm = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val l = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (pm != null && l != null) {
                runCatching { pm.addThermalStatusListener(ContextCompat.getMainExecutor(activity), l) }
                thermalListenerRegistered = true
            }
        }
    }

    private fun unregisterThermalListener() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListenerRegistered) {
            val pm = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val l = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (pm != null && l != null) runCatching { pm.removeThermalStatusListener(l) }
            thermalListenerRegistered = false
        }
    }

    private fun emitLifecycle(state: BridgeCameraLifecycleState) {
        mainHandler.post { telemetryApi.onCameraStateChanged(state) {} }
    }

    private fun emitError(code: String, message: String, recoverable: Boolean) {
        mainHandler.post { telemetryApi.onCameraError(CameraErrorDto(code, message, recoverable)) {} }
    }

    companion object {
        private const val TAG = "AiPhotographerEngine"
    }
}
