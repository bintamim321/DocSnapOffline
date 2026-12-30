package com.docsnap.offline.ui.capture

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.docsnap.offline.data.db.PageEntity
import com.docsnap.offline.data.db.PageStatus
import com.docsnap.offline.pipeline.ImagePreprocessor
import com.docsnap.offline.pipeline.NormalizedCorner
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors

/**
 * Rapid "Snap-and-Append" CameraX capture screen.
 *
 * Immediately persists each captured frame to `raw_pages/` and schedules a foreground
 * WorkManager OCR task so the shutter is instantly ready for the next page.
 */
@Composable
fun CaptureScreen(
    projectName: String,
    pages: List<PageEntity>,
    onBack: () -> Unit,
    onOpenPreview: () -> Unit,
    createNextRawFile: suspend () -> Pair<Int, File>,
    onPageCaptured: (sequenceIndex: Int, rawFile: File) -> Unit,
    onGalleryImported: (Uri) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> if (uri != null) onGalleryImported(uri) }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var detectedCorners by remember { mutableStateOf<List<NormalizedCorner>?>(null) }
    var manualCropOverlay by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val preprocessor = remember { ImagePreprocessor() }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    val pendingCount = pages.count {
        it.status == PageStatus.PENDING ||
            it.status == PageStatus.PROCESSING ||
            it.status == PageStatus.READY_TO_COMMIT
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val providerFuture = ProcessCameraProvider.getInstance(ctx)
                    providerFuture.addListener({
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                            runCatching {
                                val bmp = imageProxy.toBitmap()
                                detectedCorners = preprocessor.detectDocumentCorners(bmp)
                                bmp.recycle()
                            }
                            imageProxy.close()
                        }
                        imageCapture = capture
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                capture,
                                analysis
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )

            // Live detected document quad or manual framing guide
            DocumentQuadOverlay(
                corners = if (manualCropOverlay) defaultManualCorners() else detectedCorners,
                isManual = manualCropOverlay
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Camera permission is required for live scanning.", color = Color.White)
                Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                    Text("Grant Camera Permission")
                }
            }
        }

        // Top HUD
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Surface(
                color = Color.Black.copy(alpha = 0.6f),
                shape = MaterialTheme.shapes.medium
            ) {
                Text(
                    text = "$projectName • ${pages.size} pages",
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            IconButton(onClick = { manualCropOverlay = !manualCropOverlay }) {
                Icon(
                    Icons.Default.CropFree,
                    contentDescription = "Toggle manual corners",
                    tint = if (manualCropOverlay) Color(0xFF7FD5C2) else Color.White
                )
            }
        }

        // Bottom rapid-capture controls
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = { galleryLauncher.launch("image/*") }) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Import from gallery", tint = Color.White)
            }

            CaptureShutterButton(
                enabled = hasCameraPermission && imageCapture != null,
                onClick = {
                    val cap = imageCapture ?: return@CaptureShutterButton
                    val mainExec = ContextCompat.getMainExecutor(context)
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        val (seq, rawFile) = createNextRawFile()
                        val output = ImageCapture.OutputFileOptions.Builder(rawFile).build()
                        cap.takePicture(
                            output,
                            mainExec,
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(res: ImageCapture.OutputFileResults) {
                                    onPageCaptured(seq, rawFile)
                                }
                                override fun onError(exc: ImageCaptureException) {
                                    // Non-fatal: keep viewfinder active for next snap
                                }
                            }
                        )
                    }
                }
            )

            IconButton(onClick = onOpenPreview) {
                BadgedBox(
                    badge = {
                        if (pendingCount > 0) {
                            Badge { Text("$pendingCount") }
                        }
                    }
                ) {
                    Icon(
                        Icons.Default.Description,
                        contentDescription = "Live Markdown Preview",
                        tint = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureShutterButton(enabled: Boolean, onClick: () -> Unit) {
    FloatingActionButton(
        onClick = { if (enabled) onClick() },
        shape = CircleShape,
        containerColor = Color.White,
        contentColor = Color.Black,
        modifier = Modifier.size(68.dp)
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .background(if (enabled) Color(0xFF0F6B5C) else Color.Gray, CircleShape)
        )
    }
}

@Composable
private fun DocumentQuadOverlay(corners: List<NormalizedCorner>?, isManual: Boolean) {
    if (corners == null || corners.size != 4) return
    val strokeColor = if (isManual) Color(0xFFFFD54F) else Color(0xFF7FD5C2)
    Canvas(modifier = Modifier.fillMaxSize()) {
        val pts = corners.map { Offset(it.x * size.width, it.y * size.height) }
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            lineTo(pts[1].x, pts[1].y)
            lineTo(pts[2].x, pts[2].y)
            lineTo(pts[3].x, pts[3].y)
            close()
        }
        drawPath(path, color = strokeColor.copy(alpha = 0.14f))
        drawPath(path, color = strokeColor, style = Stroke(width = 5f))
        for (pt in pts) {
            drawCircle(color = strokeColor, radius = 10f, center = pt)
        }
    }
}

private fun defaultManualCorners() = listOf(
    NormalizedCorner(0.10f, 0.12f),
    NormalizedCorner(0.90f, 0.12f),
    NormalizedCorner(0.90f, 0.88f),
    NormalizedCorner(0.10f, 0.88f)
)
