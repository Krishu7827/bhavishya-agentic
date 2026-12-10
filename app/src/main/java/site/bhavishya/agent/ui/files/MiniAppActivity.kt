// Copyright 2026 Bhavishya. Licensed under the Apache License, Version 2.0.

package site.bhavishya.agent.ui.files

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import site.bhavishya.agent.R
import site.bhavishya.agent.files.MiniApps
import site.bhavishya.agent.ui.chat.ChatFiles
import site.bhavishya.agent.ui.theme.PhIcon
import site.bhavishya.agent.ui.theme.RoundIconButton
import site.bhavishya.agent.utils.XLog
import java.io.File
import java.net.URLDecoder

/**
 * A mini app running inside Bhavishya (Q131, Q150, Q155, Q159): full screen with a thin top bar
 * (name, ✕, ⋯ Reload · Add to home screen · Share zip · Delete). Back goes back inside the app first.
 *
 * Its files are served from its own folder on its own made-up address (https://<id>.mini.bhavishya/),
 * so its saved data stays its own. It may use the internet. It gets no phone access except, after
 * asking you (once per app, like Play Store apps), the camera, the mic, your location or a file you
 * pick — never contacts, SMS, call logs, other files, or any way to make Momo do things (no bridge
 * into Bhavishya: no JavaScript interface is added).
 */
class MiniAppActivity : ThemedActivity() {
    companion object {
        const val EXTRA_ID = "mini_app_id"
        private const val TAG = "MiniApp"

        fun start(context: Context, id: String) {
            context.startActivity(Intent(context, MiniAppActivity::class.java).putExtra(EXTRA_ID, id)
                .apply { if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            rise(context)
        }
    }

    private var app: MiniApps.App? = null
    private var web: WebView? = null
    private var fromHome = false
    override val sheetMotion: Boolean get() = !fromHome

    // Phone features asked by the page, waiting for the user's answer / Android's permission.
    private var pendingPermission: PermissionRequest? = null
    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null
    private var pendingFiles: ValueCallback<Array<Uri>>? = null
    private val ask = mutableStateOf<Pair<MiniApps.Feature, (Boolean) -> Unit>?>(null)

    private val androidPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val ok = result.values.all { it }
        pendingPermission?.let { if (ok) it.grant(it.resources) else it.deny() }
        pendingPermission = null
        pendingGeo?.let { (origin, cb) -> cb.invoke(origin, ok, false) }
        pendingGeo = null
    }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingFiles?.onReceiveValue(uris.toTypedArray())
        pendingFiles = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fromHome = intent?.action == Intent.ACTION_VIEW
        val found = MiniApps.find(intent?.getStringExtra(EXTRA_ID))
        if (found == null) {
            Toast.makeText(this, R.string.mini_gone, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        app = found
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val w = web
                if (w != null && w.canGoBack()) w.goBack() else finish()
            }
        })
        setContent { Screen(found) }
    }

    @Composable
    private fun Screen(a: MiniApps.App) {
        var menu by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        var title by remember { mutableStateOf(a.name) }
        Column(Modifier.fillMaxSize().background(colors.background).windowInsetsPadding(WindowInsets.systemBars)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp),
            ) {
                RoundIconButton(R.drawable.ph_x, stringResource(R.string.common_close), colors.textPrimary, colors.surface2, { finish() }, size = 36.dp, iconSize = 17.dp)
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                Box {
                    RoundIconButton(R.drawable.ph_dots_three, stringResource(R.string.msg_more), colors.textPrimary, colors.surface2, { menu = true }, filled = false, size = 36.dp, iconSize = 18.dp)
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = colors.aiBubble, shape = RoundedCornerShape(16.dp)) {
                        @Composable
                        fun item(icon: Int, label: Int, tint: Color = colors.textPrimary, action: () -> Unit) = DropdownMenuItem(
                            text = { Text(stringResource(label), color = tint) },
                            leadingIcon = { PhIcon(icon, tint = tint, size = 18.dp) },
                            onClick = { menu = false; action() },
                        )
                        item(R.drawable.ph_arrow_clockwise, R.string.mini_reload) { web?.reload() }
                        item(R.drawable.ph_house, R.string.mini_add_home) {
                            if (!MiniApps.addToHome(this@MiniAppActivity, a)) Toast.makeText(this@MiniAppActivity, R.string.mini_home_na, Toast.LENGTH_SHORT).show()
                        }
                        item(R.drawable.ph_share_network, R.string.mini_share) { shareZip(a) }
                        item(R.drawable.ph_trash, R.string.common_delete, site.bhavishya.agent.ui.theme.Chrome.Danger) { confirmDelete = true }
                    }
                }
            }
            AndroidView(
                factory = { ctx -> makeWebView(ctx, a) { t -> if (t.isNotBlank() && !t.startsWith("http")) title = t } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        ask.value?.let { (feature, answer) ->
            AlertDialog(
                onDismissRequest = { ask.value = null; answer(false) },
                containerColor = colors.aiBubble,
                icon = { PhIcon(featureIcon(feature), tint = colors.accent, size = 26.dp) },
                title = { Text(stringResource(R.string.mini_ask, a.name, stringResource(featureName(feature))), color = colors.textPrimary) },
                text = { Text(stringResource(R.string.mini_ask_sub), color = colors.textSecondary) },
                confirmButton = { TextButton(onClick = { ask.value = null; answer(true) }) { Text(stringResource(R.string.mini_allow), color = colors.accent) } },
                dismissButton = { TextButton(onClick = { ask.value = null; answer(false) }) { Text(stringResource(R.string.mini_deny), color = colors.textSecondary) } },
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                containerColor = colors.aiBubble,
                title = { Text(stringResource(R.string.mini_delete_q, a.name), color = colors.textPrimary) },
                text = { Text(stringResource(R.string.mini_delete_sub), color = colors.textSecondary) },
                confirmButton = {
                    TextButton(onClick = { confirmDelete = false; MiniApps.delete(a.id); finish() }) { Text(stringResource(R.string.common_delete), color = site.bhavishya.agent.ui.theme.Chrome.Danger) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) } },
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWebView(ctx: Context, a: MiniApps.App, onTitle: (String) -> Unit): WebView = WebView(ctx).apply {
        web = this
        setBackgroundColor(android.graphics.Color.WHITE)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true            // its saved data (Q151)
            @Suppress("DEPRECATION") databaseEnabled = true
            allowFileAccess = false             // nothing from the phone's files
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        val root = a.dir.canonicalFile
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host != a.host) return null // the internet (CDN scripts, fonts) is allowed (Q150)
                return serve(root, url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == a.host) return false
                // Links to other sites open in the browser, not inside the mini app.
                if (request.isForMainFrame) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }
                    return true
                }
                return false
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) { onTitle(title.orEmpty()) }

            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread { handle(a, request) }
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                runOnUiThread {
                    decide(a, MiniApps.Feature.Location) { yes ->
                        if (!yes) { callback.invoke(origin, false, false); return@decide }
                        val need = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (need.any { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) callback.invoke(origin, true, false)
                        else { pendingGeo = origin to callback; androidPermission.launch(need) }
                    }
                }
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                // Only the file you pick here reaches the app.
                pendingFiles?.onReceiveValue(null)
                pendingFiles = callback
                val types = params.acceptTypes.filter { it.isNotBlank() }.map { if (it.startsWith(".")) "*/*" else it }.ifEmpty { listOf("*/*") }
                return runCatching { pickFiles.launch(types.toTypedArray()); true }.getOrElse { pendingFiles = null; false }
            }
        }
        loadUrl("https://${a.host}/${a.entry.replace(File.separatorChar, '/')}")
    }

    /** Camera / mic asked by the page: our own question first, then Android's permission if needed. */
    private fun handle(a: MiniApps.App, request: PermissionRequest) {
        val wantsCamera = PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources
        val wantsMic = PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources
        if (!wantsCamera && !wantsMic) { request.deny(); return }
        val features = listOfNotNull(if (wantsCamera) MiniApps.Feature.Camera else null, if (wantsMic) MiniApps.Feature.Mic else null)
        fun next(i: Int) {
            if (i >= features.size) {
                val need = buildList {
                    if (wantsCamera) add(Manifest.permission.CAMERA)
                    if (wantsMic) add(Manifest.permission.RECORD_AUDIO)
                }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (need.isEmpty()) request.grant(request.resources) else { pendingPermission = request; androidPermission.launch(need.toTypedArray()) }
                return
            }
            decide(a, features[i]) { yes -> if (yes) next(i + 1) else request.deny() }
        }
        next(0)
    }

    private fun decide(a: MiniApps.App, f: MiniApps.Feature, then: (Boolean) -> Unit) {
        MiniApps.allowed(a.id, f)?.let { then(it); return }
        ask.value = f to { yes: Boolean -> MiniApps.remember(a.id, f, yes); then(yes) }
    }

    private fun featureName(f: MiniApps.Feature) = when (f) {
        MiniApps.Feature.Camera -> R.string.mini_camera
        MiniApps.Feature.Mic -> R.string.mini_mic
        MiniApps.Feature.Location -> R.string.mini_location
    }

    private fun featureIcon(f: MiniApps.Feature) = when (f) {
        MiniApps.Feature.Camera -> R.drawable.ph_camera
        MiniApps.Feature.Mic -> R.drawable.ph_microphone
        MiniApps.Feature.Location -> R.drawable.ph_map_pin
    }

    /** One file from the app's own folder; nothing outside it, ever. */
    private fun serve(root: File, url: Uri): WebResourceResponse {
        val path = URLDecoder.decode(url.path.orEmpty(), "UTF-8").trimStart('/')
        var f = File(root, path).canonicalFile
        if (!f.path.startsWith(root.path)) return notFound()
        if (f.isDirectory) f = File(f, "index.html")
        if (!f.isFile) return notFound()
        val mime = when (f.extension.lowercase()) {
            "html", "htm" -> "text/html"; "js", "mjs" -> "text/javascript"; "css" -> "text/css"; "json" -> "application/json"
            "svg" -> "image/svg+xml"; "wasm" -> "application/wasm"; "webmanifest" -> "application/manifest+json"
            else -> ChatFiles.mimeOf(f).takeIf { it != "*/*" } ?: "application/octet-stream"
        }
        val text = mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("javascript") || mime.endsWith("xml")
        return WebResourceResponse(mime, if (text) "utf-8" else null, f.inputStream()).apply {
            responseHeaders = mapOf("Cache-Control" to "no-cache")
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())

    private fun shareZip(a: MiniApps.App) {
        // Zips the app's folder into the cache and shares it.
        runCatching {
            val out = File(cacheDir, "${a.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "app" }}.zip")
            java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
                a.dir.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(a.dir).path.replace(File.separatorChar, '/')))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            ChatFiles.share(this, listOf(out))
        }.onFailure { XLog.w(TAG, "share zip failed: ${it.message}") }
    }

    override fun onDestroy() {
        pendingPermission?.deny()
        pendingFiles?.onReceiveValue(null)
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
