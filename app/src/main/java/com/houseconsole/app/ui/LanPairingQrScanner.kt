package com.houseconsole.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.houseconsole.app.core.QrDecoder
import com.houseconsole.app.kiosk.MotionWakePolicy
import java.util.concurrent.Executors

/**
 * Lightweight CameraX + pure-Kotlin QR code scanner dialog (zero binary Play-services / ZXing bloat).
 */
@Composable
internal fun LanPairingQrScannerDialog(
    onScanned: (String) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraErr by remember { mutableStateOf<String?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        hasPerm = ok
    }
    LaunchedEffect(Unit) {
        if (!hasPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Scan Setup QR", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(18.dp)) }
            }
            Spacer(Modifier.height(10.dp))
            if (!hasPerm) {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Camera permission is needed to scan setup QR codes.", style = WcType.bodySm, color = t.inkMuted)
                    Spacer(Modifier.height(10.dp))
                    TextButton(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Allow Camera", color = t.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                val mainExec = remember(ctx) { ContextCompat.getMainExecutor(ctx) }
                val analyzeExec = remember { Executors.newSingleThreadExecutor() }
                var delivered by remember { mutableStateOf(false) }

                DisposableEffect(Unit) {
                    onDispose { analyzeExec.shutdownNow() }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { viewCtx ->
                            val sv = SurfaceView(viewCtx)
                            sv.holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    val future = ProcessCameraProvider.getInstance(viewCtx)
                                    future.addListener({
                                        runCatching {
                                            val provider = future.get()
                                            val resSel = ResolutionSelector.Builder()
                                                .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                                                .build()
                                            val preview = Preview.Builder().setResolutionSelector(resSel).build().apply {
                                                setSurfaceProvider { req ->
                                                    val s = holder.surface
                                                    if (s != null && s.isValid) {
                                                        req.provideSurface(s, mainExec) {}
                                                    } else {
                                                        req.willNotProvideSurface()
                                                    }
                                                }
                                            }
                                            var lastAnalyzeMs = 0L
                                            val analysis = ImageAnalysis.Builder()
                                                .setResolutionSelector(resSel)
                                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                                .build()
                                            analysis.setAnalyzer(analyzeExec) { proxy ->
                                                try {
                                                    val now = System.currentTimeMillis()
                                                    if (!delivered && now - lastAnalyzeMs >= 120L) {
                                                        lastAnalyzeMs = now
                                                        val yPlane = proxy.planes.firstOrNull()
                                                        if (yPlane != null) {
                                                            val bytes = MotionWakePolicy.extractLumaBytes(
                                                                yPlane.buffer, proxy.width, proxy.height, yPlane.rowStride, yPlane.pixelStride,
                                                            )
                                                            val decoded = QrDecoder.decodeLuma(bytes, proxy.width, proxy.height)
                                                            if (!decoded.isNullOrBlank()) {
                                                                delivered = true
                                                                mainExec.execute { onScanned(decoded); onClose() }
                                                            }
                                                        }
                                                    }
                                                } finally {
                                                    proxy.close()
                                                }
                                            }
                                            provider.unbindAll()
                                            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                                        }.onFailure { cameraErr = it.message ?: "Camera unavailable" }
                                    }, mainExec)
                                }
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    runCatching { ProcessCameraProvider.getInstance(viewCtx).get().unbindAll() }
                                }
                            })
                            sv
                        },
                    )
                    Box(Modifier.size(210.dp).border(2.5.dp, t.accent, RoundedCornerShape(18.dp)))
                }
                cameraErr?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = WcType.bodySm, color = t.alert)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Point camera at a Home Assistant or Household Invite QR code.", style = WcType.bodySm, color = t.inkMuted)
        }
    }
}
