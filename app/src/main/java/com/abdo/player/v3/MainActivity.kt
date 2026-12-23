package com.abdo.player.v3

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris: Array<Uri>? = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun saveVocabCsv(csvContent: String, rawFilename: String) {
            val safeName = rawFilename.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "abdo_v3_worte.csv" }
            try {
                val appDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "AbdoPlayerV3")
                if (!appDir.exists()) appDir.mkdirs()
                File(appDir, safeName).writeText(csvContent, Charsets.UTF_8)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val resolver = contentResolver
                    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    val relPath = Environment.DIRECTORY_DOWNLOADS + "/AbdoPlayerV3/"
                    val existingUri = resolver.query(
                        collection,
                        arrayOf(MediaStore.MediaColumns._ID),
                        "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                        arrayOf(safeName, relPath),
                        null
                    )?.use { c ->
                        if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null
                    }
                    val targetUri = existingUri ?: resolver.insert(
                        collection,
                        ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        }
                    )
                    if (targetUri != null) {
                        resolver.openOutputStream(targetUri, "wt")?.use { out ->
                            out.write(csvContent.toByteArray(Charsets.UTF_8))
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        @JavascriptInterface
        fun fetchYouTubeSubtitles(videoId: String, lang: String) {
            Thread {
                try {
                    val urls = listOf(
                        "https://www.youtube.com/api/timedtext?v=$videoId&lang=$lang&fmt=srv3",
                        "https://www.youtube.com/api/timedtext?v=$videoId&lang=$lang&kind=asr&fmt=srv3"
                    )
                    var xmlText = ""
                    for (u in urls) {
                        val conn = URL(u).openConnection() as HttpURLConnection
                        conn.setRequestProperty(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                        )
                        conn.connectTimeout = 8000
                        conn.readTimeout = 8000
                        if (conn.responseCode == 200) {
                            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                            if (body.contains("<text") || body.contains("<p ")) {
                                xmlText = body
                                break
                            }
                        }
                    }
                    val safeXml = JSONObject.quote(xmlText)
                    runOnUiThread {
                        webView.evaluateJavascript("window.onAutoSubtitles && window.onAutoSubtitles('$lang', $safeXml);", null)
                    }
                } catch (_: Exception) {
                    runOnUiThread {
                        webView.evaluateJavascript("window.onAutoSubtitles && window.onAutoSubtitles('$lang', '');", null)
                    }
                }
            }.start()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        webView = WebView(this)
        setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("https://www.abdoplayer.local")) return false
                return false
            }
        }

        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                filePickerLauncher.launch(intent)
                return true
            }
        }

        val htmlContent = assets.open("index.html").bufferedReader().use { it.readText() }
        webView.loadDataWithBaseURL(
            "https://www.abdoplayer.local/",
            htmlContent,
            "text/html",
            "UTF-8",
            null
        )
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }
}
