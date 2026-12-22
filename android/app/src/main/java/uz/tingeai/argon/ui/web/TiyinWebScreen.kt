package uz.tingeai.argon.ui.web

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.io.ByteArrayInputStream
import kotlinx.coroutines.delay
import uniffi.argon_core.ArgonCore

private const val APP_ASSETS_HOST = "appassets.androidplatform.net"
private const val APP_ENTRY_URL = "https://$APP_ASSETS_HOST/index.html"
private const val APP_ORIGIN = "https://$APP_ASSETS_HOST"

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun TiyinWebScreen(
    core: ArgonCore,
    activity: FragmentActivity,
    locked: Boolean = false,
    pendingSharedDraft: String? = null,
    pendingSharedChannel: String? = null,
    onConsumeSharedDraft: (() -> Unit)? = null,
    onRequestPinSetup: (() -> Unit)? = null,
    onFallbackToNative: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val webViewHolder = remember { arrayOfNulls<WebView>(1) }
    val bridgeHolder = remember { arrayOfNulls<TiyinWebBridge>(1) }

    var uiReady by remember { mutableStateOf(false) }
    var loadTimedOut by remember { mutableStateOf(false) }
    var diagnosticError by remember { mutableStateOf<String?>(null) }
    var activeScannerRequest by remember { mutableStateOf<NativeScannerRequest?>(null) }

    val webViewVersion = remember {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: "неизвестно"
    }

    val lockedState = rememberUpdatedState(locked)
    val requestPinSetupState = rememberUpdatedState(onRequestPinSetup)
    val lastEmittedLockState = remember { arrayOf<Pair<Boolean, Long>?>(null) }

    LaunchedEffect(locked, uiReady) {
        val bridge = bridgeHolder[0]
        bridge?.setLocked(locked)
        if (locked) {
            val pending = activeScannerRequest
            if (pending != null) {
                activeScannerRequest = null
                pending.onComplete(NativeScannerOutput(cancelled = true, mode = pending.mode))
            }
        }
        webViewHolder[0]?.let { view -> applyLockToWebView(view, locked, pauseRendering = uiReady) }
        if (uiReady && bridge != null) {
            val stateKey = locked to bridge.currentLockEpoch()
            if (lastEmittedLockState[0] != stateKey) {
                lastEmittedLockState[0] = stateKey
                bridge.emitLockStateChanged(locked)
            }
        }
    }

    LaunchedEffect(uiReady, pendingSharedDraft, locked) {
        if (uiReady && !locked && !pendingSharedDraft.isNullOrBlank()) {
            bridgeHolder[0]?.emitSharedTextEvent(pendingSharedDraft, pendingSharedChannel)
            onConsumeSharedDraft?.invoke()
        }
    }

    LaunchedEffect(uiReady, diagnosticError) {
        if (!uiReady && diagnosticError == null) {
            delay(6_000L)
            if (!uiReady) {
                loadTimedOut = true
            }
        }
    }

    BackHandler(enabled = true) {
        val view = webViewHolder[0]
        if (view == null) {
            activity.finish()
            return@BackHandler
        }
        view.evaluateJavascript(
            "window.__tiyinHandleBack ? window.__tiyinHandleBack() : 'exit'",
        ) { rawResult ->
            val handled = rawResult?.contains("handled") == true
            if (!handled) {
                if (view.canGoBack()) {
                    view.goBack()
                } else {
                    activity.finish()
                }
            }
        }
    }

    DisposableEffect(activity) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val view = webViewHolder[0] ?: return@LifecycleEventObserver
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> view.onPause()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if (shouldResumeWebView(lockedState.value, lifecycleResumed = true)) {
                        view.onResume()
                    }
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            bridgeHolder[0]?.release()
            bridgeHolder[0] = null
            webViewHolder[0]?.let { view ->
                view.removeJavascriptInterface("__TIYIN_NATIVE__")
                view.stopLoading()
                view.destroy()
            }
            webViewHolder[0] = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ComposeColor(0xFFFAFAFC))
            .systemBarsPadding(),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val isDebuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
                if (isDebuggable) {
                    WebView.setWebContentsDebuggingEnabled(true)
                }
                WebView(ctx).apply {
                    webViewHolder[0] = this
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    setBackgroundColor(Color.parseColor("#FAFAFC"))
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        mediaPlaybackRequiresUserGesture = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                    }

                    val bridge = TiyinWebBridge(
                        core = core,
                        activity = activity,
                        webView = this,
                        scope = scope,
                        onUiReadyCallback = {
                            uiReady = true
                            loadTimedOut = false
                        },
                        onUiErrorCallback = { msg ->
                            diagnosticError = msg
                        },
                        onRequestPinSetup = { requestPinSetupState.value?.invoke() },
                        onLaunchNativeScanner = { mode, sourceCardId, callback ->
                            val prev = activeScannerRequest
                            if (prev != null) {
                                activeScannerRequest = null
                                prev.onComplete(NativeScannerOutput(cancelled = true, mode = prev.mode))
                            }
                            activeScannerRequest = NativeScannerRequest(
                                mode = mode,
                                sourceCardId = sourceCardId,
                            ) { out ->
                                activeScannerRequest = null
                                callback(out)
                            }
                        },
                        initialLocked = lockedState.value,
                    )
                    bridgeHolder[0] = bridge
                    bridge.setLocked(lockedState.value)
                    applyLockToWebView(this, lockedState.value, pauseRendering = false)
                    addJavascriptInterface(bridge, "__TIYIN_NATIVE__")

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): Boolean {
                            val uri = request?.url
                            return uri?.scheme != "https" || uri.host != APP_ASSETS_HOST
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                diagnosticError =
                                    "Ошибка загрузки (${error?.errorCode}): ${error?.description}"
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?,
                        ) {
                            if (request?.url?.host == APP_ASSETS_HOST && (errorResponse?.statusCode ?: 200) >= 400) {
                                diagnosticError =
                                    "HTTP ${errorResponse?.statusCode} для ${request.url.path}"
                            }
                        }

                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? {
                            val uri = request?.url ?: return null
                            val host = uri.host ?: ""
                            if (host == "fonts.googleapis.com" || host == "fonts.gstatic.com") {
                                return WebResourceResponse(
                                    "text/css",
                                    "UTF-8",
                                    200,
                                    "OK",
                                    mapOf("Cache-Control" to "no-store"),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            if (uri.scheme != "https" || host != APP_ASSETS_HOST) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    403,
                                    "Forbidden",
                                    emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            val relPath = TiyinWebAssets.resolveWebAssetPath(uri.path)
                                ?: return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    400,
                                    "Bad Request",
                                    emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            val assetStream = try {
                                context.assets.open("web/$relPath")
                            } catch (_: Exception) {
                                null
                            }
                            if (assetStream == null) {
                                return WebResourceResponse(
                                    "text/plain",
                                    "UTF-8",
                                    404,
                                    "Not Found",
                                    emptyMap(),
                                    ByteArrayInputStream(ByteArray(0)),
                                )
                            }
                            val mime = TiyinWebAssets.mimeTypeForAssetPath(relPath)
                            val encoding =
                                if (
                                    mime.startsWith("text/") ||
                                    mime == "application/javascript" ||
                                    mime == "application/json" ||
                                    mime == "image/svg+xml"
                                ) {
                                    "UTF-8"
                                } else {
                                    null
                                }
                            val headers = mapOf(
                                "Access-Control-Allow-Origin" to APP_ORIGIN,
                                "Vary" to "Origin",
                                "X-Content-Type-Options" to "nosniff",
                                "Cache-Control" to "no-cache",
                            )
                            return WebResourceResponse(
                                mime,
                                encoding,
                                200,
                                "OK",
                                headers,
                                assetStream,
                            )
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                            if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                diagnosticError =
                                    "JS: ${consoleMessage.message()} (${consoleMessage.lineNumber()})"
                            }
                            return super.onConsoleMessage(consoleMessage)
                        }

                        override fun onPermissionRequest(request: PermissionRequest?) {
                            if (request == null) return
                            val origin = request.origin
                            if (origin?.scheme == "https" && origin.host == APP_ASSETS_HOST) {
                                val hasAudio = ContextCompat.checkSelfPermission(
                                    ctx,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                val audioWanted =
                                    request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                                if (audioWanted && hasAudio) {
                                    request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                                    return
                                }
                            }
                            request.deny()
                        }
                    }

                    loadUrl(APP_ENTRY_URL)
                }
            },
            update = { view ->
                // Synchronously propagate lock state before any subsequent JS bridge invocation.
                bridgeHolder[0]?.setLocked(locked)
                applyLockToWebView(view, locked, pauseRendering = uiReady)
            },
        )

        if (!uiReady && (loadTimedOut || diagnosticError != null)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ComposeColor(0xFFF6F6F9))
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(uz.tingeai.argon.R.string.webview_load_failed_title),
                    color = ComposeColor(0xFF111114),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = diagnosticError ?: stringResource(uz.tingeai.argon.R.string.webview_load_timeout, webViewVersion),
                    color = ComposeColor(0xFF52525B),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "System WebView: $webViewVersion",
                    color = ComposeColor(0xFF71717A),
                    fontSize = 11.5.sp,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                ) {
                    Button(
                        onClick = {
                            diagnosticError = null
                            loadTimedOut = false
                            webViewHolder[0]?.reload()
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ComposeColor(0xFF111114),
                            contentColor = ComposeColor.White,
                        ),
                    ) {
                        Text(stringResource(uz.tingeai.argon.R.string.webview_reload))
                    }
                    if (onFallbackToNative != null) {
                        OutlinedButton(
                            onClick = onFallbackToNative,
                            shape = RoundedCornerShape(24.dp),
                        ) {
                            Text(stringResource(uz.tingeai.argon.R.string.webview_native_ui))
                        }
                    }
                }
            }
        } else if (!uiReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ComposeColor(0xFFFAFAFC)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = ComposeColor(0xFF111114))
            }
        }

        activeScannerRequest?.let { scannerReq ->
            QrReceiptScannerOverlay(
                request = scannerReq,
                core = core,
            )
        }
    }
}

internal fun shouldResumeWebView(locked: Boolean, lifecycleResumed: Boolean): Boolean =
    !locked && lifecycleResumed

private fun applyLockToWebView(view: WebView, locked: Boolean, pauseRendering: Boolean) {
    if (locked) {
        view.clearFocus()
        view.context.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(view.windowToken, 0)
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (pauseRendering) view.onPause()
    } else {
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        view.onResume()
    }
}
