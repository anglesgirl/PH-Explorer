package app.phexplorer

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.provider.Settings
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var splashOverlay: LinearLayout
    private lateinit var statusLabel: TextView
    private lateinit var webView: WebView
    private var customFullscreenView: View? = null
    private var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val localUrl = "http://127.0.0.1:8765/"
    private val apkDownloadBusy = AtomicBoolean(false)
    private var pendingApkFile: File? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = filePathCallback
        filePathCallback = null
        if (cb != null) {
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            cb.onReceiveValue(uris)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.parseColor("#0F0F0F")
        window.navigationBarColor = Color.parseColor("#0F0F0F")

        val prefs = getSharedPreferences("phe_app_meta", MODE_PRIVATE)
        if (prefs.getBoolean("privacy_screen_secure", false)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0F0F0F"))
            // Dynamic wake-lock: enabled via AndroidBridge only while video is actively playing
            keepScreenOn = false
        }

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0F0F0F"))
            visibility = View.INVISIBLE
        }
        configureWebView(webView)

        splashOverlay = buildSplashOverlay()

        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        rootContainer.addView(
            splashOverlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootContainer)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customFullscreenView != null) {
                    customFullscreenCallback?.onCustomViewHidden()
                    return
                }
                if (webView.visibility == View.VISIBLE) {
                    webView.evaluateJavascript(
                        "(function(){ return window.__handleAndroidBack ? window.__handleAndroidBack() : 'exit'; })()"
                    ) { raw ->
                        val res = raw?.trim()?.trim('"') ?: "exit"
                        if (res != "handled") {
                            moveTaskToBack(true)
                        }
                    }
                } else {
                    finish()
                }
            }
        })

        bootEmbeddedPythonServer()
    }

    override fun onPause() {
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode
        if (!inPip) {
            rootContainer.keepScreenOn = false
            try {
                webView.onPause()
            } catch (_: Exception) {
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        try {
            webView.onResume()
        } catch (_: Exception) {
        }
        // If user just granted "Install unknown apps" permission, auto-resume pending APK install
        val pending = pendingApkFile
        if (pending != null && pending.exists() && canInstallPackages()) {
            pendingApkFile = null
            launchApkInstallerIntent(pending)
        }
    }

    private fun buildSplashOverlay(): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0F0F0F"))
        }

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val phText = TextView(this).apply {
            text = "PH "
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }

        val expText = TextView(this).apply {
            text = " Explorer "
            textSize = 25f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#000000"))
            setBackgroundColor(Color.parseColor("#FF9000"))
            setPadding(18, 6, 18, 6)
        }

        badgeRow.addView(phText)
        badgeRow.addView(expText)

        val spinner = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#FF9000"))
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(0, pad, 0, pad / 2)
        }

        statusLabel = TextView(this).apply {
            text = "Starting local ad-free proxy..."
            textSize = 13.5f
            setTextColor(Color.parseColor("#AAAAAA"))
        }

        wrap.addView(badgeRow)
        wrap.addView(spinner)
        wrap.addView(statusLabel)
        return wrap
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = true
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        wv.addJavascriptInterface(AndroidBridge(), "AndroidBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val host = uri.host?.lowercase() ?: ""
                if (host == "127.0.0.1" || host == "localhost") {
                    return false
                }
                if (request.isForMainFrame) {
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        true
                    }
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null && url.startsWith("http://127.0.0.1")) {
                    wv.visibility = View.VISIBLE
                    splashOverlay.animate()
                        .alpha(0f)
                        .setDuration(180)
                        .withEndAction { splashOverlay.visibility = View.GONE }
                        .start()
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customFullscreenView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customFullscreenView = view
                customFullscreenCallback = callback
                rootContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                webView.visibility = View.GONE
                applyLandscapeImmersive(true)
            }

            override fun onHideCustomView() {
                val v = customFullscreenView ?: return
                rootContainer.removeView(v)
                customFullscreenView = null
                customFullscreenCallback?.onCustomViewHidden()
                customFullscreenCallback = null
                webView.visibility = View.VISIBLE
                applyLandscapeImmersive(false)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "video/*"
                    }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }
    }

    private fun applyLandscapeImmersive(fullscreen: Boolean) {
        runOnUiThread {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    private fun getAppVersionCode(): Long {
        return try {
            val pkg = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkg.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkg.versionCode.toLong()
            }
        } catch (_: Exception) {
            1L
        }
    }

    private fun bootEmbeddedPythonServer() {
        val curVerCode = getAppVersionCode()
        val prefs = getSharedPreferences("phe_app_meta", MODE_PRIVATE)
        val prevVerCode = prefs.getLong("last_ver_code", -1L)
        val isAppUpdated = curVerCode != prevVerCode

        thread(name = "PHExplorerBoot", isDaemon = true) {
            try {
                if (isAppUpdated) {
                    // Force Chaquopy AssetFinder to re-extract fresh index.html & Python modules after an APK update
                    try {
                        File(filesDir, "chaquopy/AssetFinder/app").deleteRecursively()
                    } catch (_: Exception) {
                    }
                }
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(applicationContext))
                }
                val py = Python.getInstance()
                val dataDir = (getExternalFilesDir(null) ?: filesDir).absolutePath
                py.getModule("server").callAttr("start_embedded_server", dataDir, 8765)

                // Wait until localhost health endpoint responds
                var ready = false
                for (i in 0 until 60) {
                    try {
                        val conn = (URL("http://127.0.0.1:8765/api/health").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 400
                            readTimeout = 400
                        }
                        if (conn.responseCode == 200) {
                            ready = true
                            conn.disconnect()
                            break
                        }
                        conn.disconnect()
                    } catch (_: Exception) {
                    }
                    Thread.sleep(100)
                }

                runOnUiThread {
                    if (ready) {
                        if (isAppUpdated) {
                            try {
                                webView.clearCache(true)
                            } catch (_: Exception) {
                            }
                            prefs.edit().putLong("last_ver_code", curVerCode).apply()
                        }
                        webView.loadUrl("$localUrl?v=$curVerCode")
                    } else {
                        statusLabel.text = "Failed to bind local server on 127.0.0.1:8765"
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    statusLabel.text = "Startup error: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    private fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    private fun postApkProgressToJs(pct: Int, message: String) {
        val safeMsg = JSONObject.quote(message)
        runOnUiThread {
            try {
                webView.evaluateJavascript(
                    "if(window.__onApkUpdateProgress){window.__onApkUpdateProgress($pct,$safeMsg);}",
                    null
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun launchApkInstallerIntent(apkFile: File) {
        runOnUiThread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                    pendingApkFile = apkFile
                    postApkProgressToJs(100, "Allow 'Install unknown apps' for PH-Explorer to finish updating...")
                    val permIntent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(permIntent)
                    return@runOnUiThread
                }
                val apkUri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                postApkProgressToJs(100, "Opening Android update installer...")
                startActivity(installIntent)
            } catch (e: Exception) {
                postApkProgressToJs(0, "Installer error: ${e.message ?: "Could not open APK"}")
            }
        }
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun isAndroid(): Boolean = true

        @JavascriptInterface
        fun setFullscreenLandscape(enable: Boolean) {
            applyLandscapeImmersive(enable)
        }

        @JavascriptInterface
        fun setKeepScreenOn(enable: Boolean) {
            runOnUiThread {
                rootContainer.keepScreenOn = enable
            }
        }

        @JavascriptInterface
        fun setPrivacyScreen(enable: Boolean) {
            val prefs = getSharedPreferences("phe_app_meta", MODE_PRIVATE)
            prefs.edit().putBoolean("privacy_screen_secure", enable).apply()
            runOnUiThread {
                if (enable) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }

        private fun carrierLabelForPlmn(plmn: String, name: String): String {
            // MCC/MNC-first mapping (460 = China). 广电 46015 per public PLMN
            // tables (CSDN/Huawei docs); 46020 中国铁通 is treated as mobile
            // group but kept visible via the raw PLMN in diagnostics.
            val code = plmn.trim()
            val n = name.trim().lowercase()
            return when {
                code.startsWith("46015") || "广电" in n || "broadcast" in n || "cbn" in n -> "broadcast"
                code.startsWith("46011") || code.startsWith("46003") || code.startsWith("46005") -> "telecom"
                code.startsWith("46000") || code.startsWith("46002") || code.startsWith("46004") ||
                    code.startsWith("46007") || code.startsWith("46008") || code.startsWith("46013") ||
                    code.startsWith("46020") -> "mobile"
                code.startsWith("46001") || code.startsWith("46006") || code.startsWith("46009") ||
                    code.startsWith("46010") -> "unicom"
                code.isNotEmpty() -> "other"
                "telecom" in n || "ctcc" in n || "中国电信" in n -> "telecom"
                "mobile" in n || "cmcc" in n || "中国移动" in n -> "mobile"
                "unicom" in n || "cucc" in n || "中国联通" in n -> "unicom"
                n.isNotEmpty() -> "other"
                else -> "unknown"
            }
        }

        @JavascriptInterface
        fun getCarrierInfoJson(): String {
            // v1.8.8: identify the carrier of the DEFAULT DATA subscription,
            // not whatever the default TelephonyManager happens to report.
            // Root cause of "everything shows China Telecom": the old code
            // read the plain TelephonyManager, which on dual-SIM phones
            // follows the default voice/SIM slot, while mobile data may be
            // on the other slot (e.g. 广电 card using 移动 network).
            // Uses only ACCESS_NETWORK_STATE (already declared): creating a
            // per-subscription TelephonyManager + reading operator fields
            // needs no READ_PHONE_STATE. Returns a JSON string with raw
            // evidence fields for diagnostics.
            return try {
                val baseTm = getSystemService(TELEPHONY_SERVICE) as? TelephonyManager
                var dataTm: TelephonyManager? = null
                var dataSubId = -1
                try {
                    val sm = getSystemService(SubscriptionManager::class.java)
                    val defData = sm?.defaultDataSubscriptionId ?: -1
                    dataSubId = defData
                    if (defData >= 0 && baseTm != null) {
                        dataTm = baseTm.createForSubscriptionId(defData)
                    }
                } catch (_: Exception) {
                }
                val tm = dataTm ?: baseTm
                val netName = tm?.networkOperatorName?.trim().orEmpty()
                val netCode = tm?.networkOperator?.trim().orEmpty()
                val simName = tm?.simOperatorName?.trim().orEmpty()
                val simCode = tm?.simOperator?.trim().orEmpty()
                val label = carrierLabelForPlmn(netCode, netName)
                val simLabel = carrierLabelForPlmn(simCode, simName)
                val obj = JSONObject()
                obj.put("carrier", label)
                obj.put("sim_carrier", simLabel)
                obj.put("network_operator_name", netName)
                obj.put("network_operator", netCode)
                obj.put("sim_operator_name", simName)
                obj.put("sim_operator", simCode)
                obj.put("data_subscription_id", dataSubId)
                obj.put("mismatch", label != simLabel)
                obj.toString()
            } catch (e: Exception) {
                JSONObject().put("carrier", "unknown").put("error", e.message ?: "error").toString()
            }
        }

        @JavascriptInterface
        fun getCarrierLabel(): String {
            // Back-compat: derive from the data-subscription detection above.
            return try {
                val info = JSONObject(getCarrierInfoJson())
                info.optString("carrier", "unknown").ifBlank { "unknown" }
            } catch (_: Exception) {
                "unknown"
            }
        }

        @JavascriptInterface
        fun shareDiagnosticFile(fileName: String, content: String): String {
            // Write the diagnostics JSON to cache and open the system share
            // sheet (ACTION_SEND, application/json) so the user can send the
            // file straight to Telegram etc. instead of copy-pasting text
            // that is too long. Returns "ok" / "error: ...".
            return try {
                val safeName = fileName.trim().ifBlank { "ph-explorer-diagnostics.json" }
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                val dir = File(cacheDir, "diagnostics").apply { mkdirs() }
                val outFile = File(dir, safeName)
                outFile.writeText(content, Charsets.UTF_8)
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    outFile
                )
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, safeName)
                    putExtra(Intent.EXTRA_TEXT, safeName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(sendIntent, "Share diagnostics file").apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    try {
                        startActivity(chooser)
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "Share failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
                "ok"
            } catch (e: Exception) {
                "error: ${e.message}"
            }
        }

        @JavascriptInterface
        fun isPrivacyScreenEnabled(): Boolean {
            return getSharedPreferences("phe_app_meta", MODE_PRIVATE)
                .getBoolean("privacy_screen_secure", false)
        }

        @JavascriptInterface
        fun downloadAndInstallApk(apkUrl: String) {
            val cleanUrl = apkUrl.trim()
            if (
                !cleanUrl.startsWith("https://github.com/Ultron20U/PH-Explorer/") &&
                !cleanUrl.startsWith("https://objects.githubusercontent.com/")
            ) {
                postApkProgressToJs(0, "Blocked untrusted APK update URL")
                return
            }
            if (!apkDownloadBusy.compareAndSet(false, true)) {
                return
            }

            thread(name = "PHExplorerApkUpdater", isDaemon = true) {
                try {
                    val baseCache = externalCacheDir ?: cacheDir
                    val updateDir = File(baseCache, "updates").apply { mkdirs() }
                    val outFile = File(updateDir, "PH-Explorer-Update.apk")
                    if (outFile.exists()) outFile.delete()

                    var currentUrl = cleanUrl
                    var conn: HttpURLConnection? = null
                    for (hop in 0 until 6) {
                        val parsedHop = URL(currentUrl)
                        val hopHost = (parsedHop.host ?: "").lowercase()
                        val allowedHost = hopHost == "github.com" ||
                            hopHost.endsWith(".github.com") ||
                            hopHost == "githubusercontent.com" ||
                            hopHost.endsWith(".githubusercontent.com")
                        if (parsedHop.protocol.lowercase() != "https" || !allowedHost) {
                            postApkProgressToJs(0, "Blocked untrusted update redirect host")
                            return@thread
                        }
                        val c = (parsedHop.openConnection() as HttpURLConnection).apply {
                            instanceFollowRedirects = false
                            connectTimeout = 15000
                            readTimeout = 30000
                            setRequestProperty("User-Agent", "PH-Explorer-Android-Updater")
                        }
                        val code = c.responseCode
                        if (code in listOf(301, 302, 303, 307, 308)) {
                            val loc = c.getHeaderField("Location") ?: break
                            c.disconnect()
                            currentUrl = URL(parsedHop, loc).toString()
                            continue
                        }
                        conn = c
                        break
                    }

                    if (conn == null || conn.responseCode != 200) {
                        val code = conn?.responseCode ?: 0
                        conn?.disconnect()
                        postApkProgressToJs(0, "Download failed (HTTP $code)")
                        return@thread
                    }

                    val totalBytes = conn.contentLengthLong
                    var downloaded = 0L
                    var lastPct = -1

                    conn.inputStream.use { input ->
                        FileOutputStream(outFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                if (totalBytes > 0) {
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(1, 99)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        val mbDone = String.format("%.1f", downloaded / (1024.0 * 1024.0))
                                        val mbTot = String.format("%.1f", totalBytes / (1024.0 * 1024.0))
                                        postApkProgressToJs(pct, "Downloading update... $pct% ($mbDone / $mbTot MB)")
                                    }
                                }
                            }
                        }
                    }
                    conn.disconnect()

                    if ((totalBytes > 0L && outFile.length() != totalBytes) || outFile.length() < 1024 * 1024) {
                        if (outFile.exists()) outFile.delete()
                        postApkProgressToJs(0, "Downloaded APK was incomplete — please retry")
                        return@thread
                    }
                    launchApkInstallerIntent(outFile)
                } catch (e: Exception) {
                    postApkProgressToJs(0, "Update error: ${e.message ?: e.javaClass.simpleName}")
                } finally {
                    apkDownloadBusy.set(false)
                }
            }
        }

        @JavascriptInterface
        fun enterPip() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    try {
                        val params = PictureInPictureParams.Builder()
                            .setAspectRatio(Rational(16, 9))
                            .build()
                        enterPictureInPictureMode(params)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
