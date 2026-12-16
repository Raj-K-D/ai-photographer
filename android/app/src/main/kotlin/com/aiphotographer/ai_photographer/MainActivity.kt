package com.aiphotographer.ai_photographer

import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraHostApi
import com.aiphotographer.ai_photographer.camera_engine.bridge.CameraTelemetryApi
import com.aiphotographer.ai_photographer.camera_engine.camera.CameraSessionController
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {
    private var controller: CameraSessionController? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        val telemetryApi = CameraTelemetryApi(messenger)
        val session = CameraSessionController(this, flutterEngine.renderer, telemetryApi)
        controller = session
        CameraHostApi.setUp(messenger, session)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        controller?.disposeCamera {}
        CameraHostApi.setUp(flutterEngine.dartExecutor.binaryMessenger, null)
        controller = null
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
