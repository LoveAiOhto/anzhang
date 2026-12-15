package cn.anzuo.ledger

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher
import java.io.ByteArrayInputStream
import java.io.IOException

class MainActivity : Activity() {
    private val ledger get() = application as LedgerApplication
    private lateinit var web: WebView
    private lateinit var commands: LedgerCommands
    private var port: WebMessagePort? = null
    private var imagePicker: ValueCallback<Array<Uri>>? = null
    private val observer: () -> Unit = { send("changed") }

    private val timeChange = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = send("changed")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        commands = LedgerCommands(this, ledger)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val container = FrameLayout(this)
        container.setBackgroundColor(Color.rgb(245, 246, 240))
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            container.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
                WindowInsets.CONSUMED
            }
        }
        web = WebView(this).apply {
            setBackgroundColor(Color.rgb(245, 246, 240))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams,
                ): Boolean {
                    imagePicker?.onReceiveValue(null)
                    imagePicker = callback
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                    try {
                        startActivityForResult(intent, PICK_IMAGE)
                    } catch (_: ActivityNotFoundException) {
                        imagePicker = null
                        callback.onReceiveValue(null)
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                    assetsOnly(request)

                override fun onPageFinished(view: WebView, url: String) {
                    if (url == HOME && view.url == HOME && port == null) connect()
                }
            }
        }
        container.addView(web)
        setContentView(container)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (port == null) finish() else send("back")
            }
        }
        web.loadUrl(HOME)
    }

    override fun onStart() {
        super.onStart()
        ledger.observe(observer)
        val dates = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeChange, dates, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(timeChange, dates)
    }

    override fun onResume() {
        super.onResume()
        commands.reconnectListener()
        send("changed")
        ledger.io.execute {
            ledger.budget.check()
            SyncJob.enqueue(ledger)
        }
    }

    override fun onPause() {
        send("pause")
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(timeChange)
        ledger.removeObserver(observer)
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        ledger.io.execute {
            ledger.budget.check()
            ledger.changed()
        }
    }

    @Deprecated("Returns the selected local image to the WebView file input.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_IMAGE) return
        val callback = imagePicker
        imagePicker = null
        val uri = data?.data?.takeIf { resultCode == RESULT_OK && it.scheme == ContentResolver.SCHEME_CONTENT }
        callback?.onReceiveValue(uri?.let { arrayOf(it) })
    }

    @Deprecated("Delegates the Android back button to the local Vue interface.")
    override fun onBackPressed() {
        if (port == null) super.onBackPressed() else send("back")
    }

    override fun onDestroy() {
        imagePicker?.onReceiveValue(null)
        imagePicker = null
        port?.close()
        port = null
        (web.parent as? FrameLayout)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    private fun connect() {
        val (native, page) = web.createWebMessageChannel()
        native.setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                commands.handle(message.data.orEmpty()) { reply ->
                    if (this@MainActivity.port === port) port.postMessage(WebMessage(reply))
                }
            }
        })
        port = native
        web.postWebMessage(WebMessage("anzuo-connect", arrayOf(page)), Uri.parse(ORIGIN))
    }

    private fun send(event: String) {
        port?.postMessage(WebMessage("{\"event\":\"$event\"}"))
    }

    private fun assetsOnly(request: WebResourceRequest): WebResourceResponse {
        val url = request.url
        val path = url.encodedPath.orEmpty()
        if (request.method != "GET" || url.scheme != "https" || url.encodedAuthority != HOST ||
            url.query != null || !ASSET.matches(path)
        ) return notFound()
        val type = when (path.substringAfterLast('.')) {
            "js" -> "text/javascript"
            "css" -> "text/css"
            else -> "text/html"
        }
        return try {
            WebResourceResponse(type, "UTF-8", 200, "OK",
                mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"), assets.open(path.removePrefix("/assets/")))
        } catch (_: IOException) {
            notFound()
        }
    }

    private fun notFound() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        private const val PICK_IMAGE = 11
        private const val HOST = "appassets.androidplatform.net"
        private const val ORIGIN = "https://" + HOST
        private const val HOME = ORIGIN + "/assets/web/index.html"
        private val ASSET = Regex("/assets/web/(?:index\\.html|ledger\\.(?:css|js))")
    }
}
