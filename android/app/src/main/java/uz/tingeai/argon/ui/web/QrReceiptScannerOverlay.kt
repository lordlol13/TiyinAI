package uz.tingeai.argon.ui.web

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import uz.tingeai.argon.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.argon_core.ArgonCoreInterface
import uz.tingeai.argon.vision.BillOcrEngine
import uz.tingeai.argon.vision.BillScanOutcome

internal data class NativeScannerOutput(
    val cancelled: Boolean = false,
    val mode: String = "qr",
    val rawQr: String? = null,
    val billOutcome: BillScanOutcome? = null,
)

internal class NativeScannerRequest(
    val mode: String,
    val sourceCardId: String,
    val onComplete: (NativeScannerOutput) -> Unit,
)

@Composable
internal fun QrReceiptScannerOverlay(
    request: NativeScannerRequest,
    core: ArgonCoreInterface,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var permissionAsked by remember { mutableStateOf(false) }
    var busyProcessing by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var statusHint by remember {
        mutableStateOf(
            if (request.mode == "ocr") {
                context.getString(R.string.scanner_hint_ocr)
            } else {
                context.getString(R.string.scanner_hint_qr)
            },
        )
    }

    val textureViewHolder = remember { arrayOfNulls<TextureView>(1) }
    val sessionHolder = remember { arrayOfNulls<CameraCaptureSession>(1) }
    val previewRequestBuilderHolder = remember { arrayOfNulls<CaptureRequest.Builder>(1) }
    val scanCompleted = remember { AtomicBoolean(false) }

    fun finishOnce(out: NativeScannerOutput) {
        if (scanCompleted.compareAndSet(false, true)) {
            request.onComplete(out)
        }
    }

    BackHandler(enabled = true) {
        finishOnce(NativeScannerOutput(cancelled = true, mode = request.mode))
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPerm = granted
        if (!granted) {
            statusHint = context.getString(R.string.scanner_perm_denied)
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null || busyProcessing) return@rememberLauncherForActivityResult
        busyProcessing = true
        statusHint = context.getString(R.string.scanner_processing)
        scope.launch {
            var outcome: NativeScannerOutput? = null
            try {
                outcome = withContext(Dispatchers.IO) {
                    val bmp = decodeScaledBitmapFromUri(context, uri, maxDim = 1600)
                    if (bmp == null) {
                        null
                    } else {
                        try {
                            runCatching { BillOcrEngine.initialize(context.applicationContext) }
                            if (request.mode == "qr") {
                                val directQr = BillOcrEngine.decodeQrFromBitmap(bmp)
                                if (!directQr.isNullOrBlank()) {
                                    NativeScannerOutput(
                                        cancelled = false,
                                        mode = request.mode,
                                        rawQr = directQr,
                                        billOutcome = null,
                                    )
                                } else {
                                    val ocr = BillOcrEngine.scanBillBitmap(
                                        context = context.applicationContext,
                                        core = core,
                                        sourceCardId = request.sourceCardId,
                                        bitmap = bmp,
                                    )
                                    NativeScannerOutput(
                                        cancelled = false,
                                        mode = "ocr",
                                        rawQr = ocr.soliqQr?.rawUrl,
                                        billOutcome = ocr,
                                    )
                                }
                            } else {
                                val ocr = BillOcrEngine.scanBillBitmap(
                                    context = context.applicationContext,
                                    core = core,
                                    sourceCardId = request.sourceCardId,
                                    bitmap = bmp,
                                )
                                NativeScannerOutput(
                                    cancelled = false,
                                    mode = "ocr",
                                    rawQr = ocr.soliqQr?.rawUrl,
                                    billOutcome = ocr,
                                )
                            }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                outcome = null
            } finally {
                busyProcessing = false
            }
            if (outcome != null) {
                finishOnce(outcome)
            } else {
                statusHint = context.getString(R.string.scanner_image_error)
            }
        }
    }

    LaunchedEffect(hasCameraPerm) {
        if (!hasCameraPerm && !permissionAsked) {
            permissionAsked = true
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun applyTorch(nextTorch: Boolean) {
        torchEnabled = nextTorch
        val builder = previewRequestBuilderHolder[0] ?: return
        val session = sessionHolder[0] ?: return
        runCatching {
            builder.set(
                CaptureRequest.FLASH_MODE,
                if (nextTorch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF,
            )
            session.setRepeatingRequest(builder.build(), null, null)
        }
    }

    fun captureCurrentFrameForOcr() {
        if (busyProcessing) return
        val tv = textureViewHolder[0]
        val frame = tv?.bitmap
        if (frame == null) {
            statusHint = context.getString(R.string.scanner_camera_starting)
            return
        }
        busyProcessing = true
        statusHint = context.getString(R.string.scanner_processing)
        scope.launch {
            var out: NativeScannerOutput? = null
            try {
                out = withContext(Dispatchers.IO) {
                    try {
                        runCatching { BillOcrEngine.initialize(context.applicationContext) }
                        val directQr = BillOcrEngine.decodeQrFromBitmap(frame)
                        if (!directQr.isNullOrBlank() && request.mode == "qr") {
                            NativeScannerOutput(
                                cancelled = false,
                                mode = "qr",
                                rawQr = directQr,
                                billOutcome = null,
                            )
                        } else {
                            val res = BillOcrEngine.scanBillBitmap(
                                context = context.applicationContext,
                                core = core,
                                sourceCardId = request.sourceCardId,
                                bitmap = frame,
                            )
                            NativeScannerOutput(
                                cancelled = false,
                                mode = "ocr",
                                rawQr = directQr ?: res.soliqQr?.rawUrl,
                                billOutcome = res,
                            )
                        }
                    } finally {
                        frame.recycle()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                runCatching { if (!frame.isRecycled) frame.recycle() }
                throw e
            } catch (_: Throwable) {
                runCatching { if (!frame.isRecycled) frame.recycle() }
                out = null
            } finally {
                busyProcessing = false
            }
            if (out != null) {
                finishOnce(out)
            } else {
                statusHint = context.getString(R.string.scanner_image_error)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
            .systemBarsPadding(),
    ) {
        if (hasCameraPerm) {
            Camera2ScannerPreview(
                mode = request.mode,
                textureViewHolder = textureViewHolder,
                sessionHolder = sessionHolder,
                previewRequestBuilderHolder = previewRequestBuilderHolder,
                onQrDecoded = { qrText ->
                    finishOnce(
                        NativeScannerOutput(
                            cancelled = false,
                            mode = request.mode,
                            rawQr = qrText,
                            billOutcome = null,
                        ),
                    )
                },
                onCameraError = { errMsg ->
                    statusHint = errMsg
                },
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.scanner_camera_perm_title),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.scanner_camera_perm_desc),
                    color = Color(0xFFA1A1AA),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF111114)),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Text(stringResource(R.string.scanner_camera_perm_btn), fontWeight = FontWeight.Medium)
                }
            }
        }

        Box(
            modifier = Modifier
                .size(250.dp)
                .align(Alignment.Center),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 4.dp.toPx()
                val corner = 34.dp.toPx()
                val color = if (request.mode == "ocr") Color(0xFFD4AF37) else Color(0xFF10B981)
                drawLine(color, Offset(0f, 0f), Offset(corner, 0f), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, 0f), Offset(0f, corner), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width, 0f), Offset(size.width - corner, 0f), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width, 0f), Offset(size.width, corner), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, size.height), Offset(corner, size.height), stroke, StrokeCap.Round)
                drawLine(color, Offset(0f, size.height), Offset(0f, size.height - corner), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width, size.height), Offset(size.width - corner, size.height), stroke, StrokeCap.Round)
                drawLine(color, Offset(size.width, size.height), Offset(size.width, size.height - corner), stroke, StrokeCap.Round)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { finishOnce(NativeScannerOutput(cancelled = true, mode = request.mode)) },
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0x88111114),
                    contentColor = Color.White,
                ),
            ) {
                Text(stringResource(R.string.btn_close), fontSize = 13.sp)
            }

            Text(
                text = if (request.mode == "ocr") stringResource(R.string.scanner_title_ocr) else stringResource(R.string.scanner_title_qr),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )

            OutlinedButton(
                onClick = { applyTorch(!torchEnabled) },
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (torchEnabled) Color(0xFFD4AF37) else Color(0x88111114),
                    contentColor = if (torchEnabled) Color(0xFF111114) else Color.White,
                ),
            ) {
                Text(if (torchEnabled) stringResource(R.string.scanner_torch_on) else stringResource(R.string.scanner_torch_off), fontSize = 12.sp)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color(0xCC0A0A0D))
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = statusHint,
                color = Color(0xFFE4E4E7),
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (busyProcessing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    color = Color.White,
                    strokeWidth = 2.5.dp,
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { captureCurrentFrameForOcr() },
                    enabled = hasCameraPerm && !busyProcessing,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF111114),
                    ),
                ) {
                    Text(
                        text = if (request.mode == "ocr") stringResource(R.string.scanner_btn_capture_ocr) else stringResource(R.string.scanner_btn_capture_qr),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                OutlinedButton(
                    onClick = { galleryLauncher.launch("image/*") },
                    enabled = !busyProcessing,
                    modifier = Modifier.height(46.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0x33FFFFFF),
                        contentColor = Color.White,
                    ),
                ) {
                    Text(stringResource(R.string.scanner_btn_gallery), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun Camera2ScannerPreview(
    mode: String,
    textureViewHolder: Array<TextureView?>,
    sessionHolder: Array<CameraCaptureSession?>,
    previewRequestBuilderHolder: Array<CaptureRequest.Builder?>,
    onQrDecoded: (String) -> Unit,
    onCameraError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val cameraDeviceHolder = remember { arrayOfNulls<CameraDevice>(1) }
    val imageReaderHolder = remember { arrayOfNulls<ImageReader>(1) }
    val previewSurfaceHolder = remember { arrayOfNulls<Surface>(1) }
    val handlerThread = remember { HandlerThread("TiyinCamera2").apply { start() } }
    val bgHandler = remember { Handler(handlerThread.looper) }
    val decodingBusy = remember { AtomicBoolean(false) }
    val lastAnalyzeMs = remember { longArrayOf(0L) }
    val mlKitTicks = remember { intArrayOf(0) }

    fun postCameraError(msg: String) {
        scope.launch(Dispatchers.Main) { onCameraError(msg) }
    }

    fun closeCamera() {
        runCatching { sessionHolder[0]?.close() }
        sessionHolder[0] = null
        previewRequestBuilderHolder[0] = null
        runCatching { cameraDeviceHolder[0]?.close() }
        cameraDeviceHolder[0] = null
        runCatching { imageReaderHolder[0]?.close() }
        imageReaderHolder[0] = null
        runCatching { previewSurfaceHolder[0]?.release() }
        previewSurfaceHolder[0] = null
    }

    DisposableEffect(Unit) {
        onDispose {
            closeCamera()
            runCatching { handlerThread.quitSafely() }
        }
    }

    fun startCamera(surfaceTexture: SurfaceTexture, viewWidth: Int, viewHeight: Int) {
        closeCamera()
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) {
            onCameraError("Сервис камеры недоступен")
            return
        }
        val cameraId = runCatching {
            manager.cameraIdList.firstOrNull { id ->
                val chars = manager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull()
        }.getOrNull()
        if (cameraId == null) {
            onCameraError("Камера на устройстве не найдена — выберите фото из галереи")
            return
        }

        val previewSize = Size(1280, 720)
        val analyzeSize = Size(960, 540)
        surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(surfaceTexture)
        previewSurfaceHolder[0] = previewSurface

        val reader = ImageReader.newInstance(
            analyzeSize.width,
            analyzeSize.height,
            ImageFormat.YUV_420_888,
            2,
        )
        imageReaderHolder[0] = reader
        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                if (mode != "qr") return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                if (now - lastAnalyzeMs[0] < 220L || !decodingBusy.compareAndSet(false, true)) {
                    return@setOnImageAvailableListener
                }
                lastAnalyzeMs[0] = now

                val yPlane = image.planes.firstOrNull() ?: run {
                    decodingBusy.set(false)
                    return@setOnImageAvailableListener
                }
                val w = image.width
                val h = image.height
                val rowStride = yPlane.rowStride
                val yBuffer = yPlane.buffer
                val luminance = ByteArray(w * h)
                if (rowStride == w) {
                    yBuffer.get(luminance, 0, luminance.size)
                } else {
                    for (row in 0 until h) {
                        yBuffer.position(row * rowStride)
                        yBuffer.get(luminance, row * w, minOf(w, yBuffer.remaining()))
                    }
                }
                val zxingHit = BillOcrEngine.decodeQrFromLuminance(luminance, w, h)
                if (!zxingHit.isNullOrBlank()) {
                    decodingBusy.set(false)
                    scope.launch(Dispatchers.Main) { onQrDecoded(zxingHit) }
                    return@setOnImageAvailableListener
                }

                mlKitTicks[0]++
                if (mlKitTicks[0] % 4 == 0) {
                    scope.launch(Dispatchers.Main) {
                        val bmp = runCatching { textureViewHolder[0]?.bitmap }.getOrNull()
                        if (bmp == null) {
                            decodingBusy.set(false)
                            return@launch
                        }
                        val mlHit = withContext(Dispatchers.Default) {
                            try {
                                BillOcrEngine.decodeQrFromBitmap(bmp)
                            } finally {
                                bmp.recycle()
                            }
                        }
                        decodingBusy.set(false)
                        if (!mlHit.isNullOrBlank()) {
                            onQrDecoded(mlHit)
                        }
                    }
                    return@setOnImageAvailableListener
                }
                decodingBusy.set(false)
            } catch (_: Throwable) {
                decodingBusy.set(false)
            } finally {
                image.close()
            }
        }, bgHandler)

        runCatching {
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDeviceHolder[0] = camera
                        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                            addTarget(previewSurface)
                            addTarget(reader.surface)
                            set(
                                CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                            )
                        }
                        previewRequestBuilderHolder[0] = builder
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(previewSurface, reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    sessionHolder[0] = session
                                    runCatching {
                                        session.setRepeatingRequest(builder.build(), null, bgHandler)
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    postCameraError("Не удалось запустить поток камеры — используйте «Галерея»")
                                }
                            },
                            bgHandler,
                        )
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        postCameraError("Ошибка камеры ($error) — используйте «Галерея»")
                    }
                },
                bgHandler,
            )
        }.onFailure {
            onCameraError("Не удалось открыть камеру: ${it.message ?: "проверьте разрешения"}")
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            TextureView(ctx).apply {
                textureViewHolder[0] = this
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        startCamera(surface, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        closeCamera()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
    )
}

private fun decodeScaledBitmapFromUri(context: Context, uri: Uri, maxDim: Int): Bitmap? {
    val resolver = context.contentResolver
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, boundsOpts)
    }
    val w = boundsOpts.outWidth
    val h = boundsOpts.outHeight
    if (w <= 0 || h <= 0) return null

    var sampleSize = 1
    while (maxOf(w / sampleSize, h / sampleSize) > maxDim) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    return resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, decodeOpts)
    }
}
