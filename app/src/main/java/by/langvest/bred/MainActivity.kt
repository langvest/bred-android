package by.langvest.bred

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.provider.MediaStore
import android.view.WindowManager
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import by.langvest.bred.bridge.BridgeOrigins
import by.langvest.bred.bridge.NativeBridgeController
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var bridgeController: NativeBridgeController
    private lateinit var allowedPwaOrigins: Set<String>

    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCameraUri: Uri? = null
    private var pendingCameraFile: File? = null

    private val loginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (::bridgeController.isInitialized) {
            bridgeController.onLoginResult(result.resultCode, result.data)
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileCallback
        val cameraUri = pendingCameraUri
        val cameraFile = pendingCameraFile
        pendingFileCallback = null
        pendingCameraUri = null
        pendingCameraFile = null

        if (callback == null) {
            cameraFile?.delete()
            return@registerForActivityResult
        }

        if (cameraUri != null) {
            if (result.resultCode == RESULT_OK && cameraFile?.exists() == true && cameraFile.length() > 0L) {
                callback.onReceiveValue(arrayOf(cameraUri))
            } else {
                cameraFile?.delete()
                callback.onReceiveValue(null)
            }
            return@registerForActivityResult
        }

        callback.onReceiveValue(parseFileChooserResult(result.resultCode, result.data))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContentView(R.layout.activity_main)

        val root = findViewById<android.view.View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }

        allowedPwaOrigins = BuildConfig.PWA_ORIGINS
            .split(',')
            .mapNotNull { BridgeOrigins.normalizeOrigin(it) }
            .toSet()

        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        webView = findViewById(R.id.pwaWebView)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                cancelPendingFileChooser()
                pendingFileCallback = filePathCallback
                if (filePathCallback == null || fileChooserParams == null) {
                    pendingFileCallback = null
                    return false
                }

                return try {
                    if (fileChooserParams.isCaptureEnabled) {
                        launchCamera(fileChooserParams)
                    } else {
                        launchFilePicker(fileChooserParams)
                    }
                } catch (_: Exception) {
                    cancelPendingFileChooser()
                    false
                }
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return true
                val origin = BridgeOrigins.normalizeOrigin(uri.toString())
                if (origin != null && origin in allowedPwaOrigins) {
                    return false
                }
                val scheme = uri.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) {
                    }
                }
                return true
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        bridgeController = NativeBridgeController(
            activity = this,
            webView = webView,
            allowedPwaOrigins = allowedPwaOrigins,
            appVersion = BuildConfig.VERSION_NAME,
            userAgent = webView.settings.userAgentString,
            launchLogin = { intent -> loginLauncher.launch(intent) },
        )
        bridgeController.attach()

        if (savedInstanceState == null) {
            webView.loadUrl(BuildConfig.START_URL)
        }
    }

    private fun launchCamera(params: WebChromeClient.FileChooserParams): Boolean {
        val photosDir = File(cacheDir, PHOTOS_DIR).apply { mkdirs() }
        cleanupOldPhotos(photosDir)
        val photoFile = File.createTempFile("photo_", ".jpg", photosDir)
        val uri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            photoFile
        )
        pendingCameraFile = photoFile
        pendingCameraUri = uri
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = ClipData.newRawUri("photo", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        return try {
            fileChooserLauncher.launch(intent)
            true
        } catch (_: Exception) {
            pendingCameraFile?.delete()
            pendingCameraFile = null
            pendingCameraUri = null
            launchFilePicker(params)
        }
    }

    private fun launchFilePicker(params: WebChromeClient.FileChooserParams): Boolean {
        val intent = params.createIntent().apply {
            if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
        return try {
            fileChooserLauncher.launch(intent)
            true
        } catch (_: Exception) {
            cancelPendingFileChooser()
            false
        }
    }

    private fun parseFileChooserResult(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != RESULT_OK || data == null) return null
        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            val uris = ArrayList<Uri>(clipData.itemCount)
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index).uri?.let { uris.add(it) }
            }
            if (uris.isNotEmpty()) return uris.toTypedArray()
        }
        return data.data?.let { arrayOf(it) }
    }

    private fun cancelPendingFileChooser() {
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (pendingCameraUri != null) {
            pendingCameraFile?.delete()
        }
        pendingCameraUri = null
        pendingCameraFile = null
        callback?.onReceiveValue(null)
    }

    private fun cleanupOldPhotos(dir: File) {
        val cutoff = System.currentTimeMillis() - PHOTO_TTL_MS
        try {
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        if (::bridgeController.isInitialized) {
            bridgeController.onHostResume()
        }
    }

    override fun onDestroy() {
        cancelPendingFileChooser()
        try {
            bridgeController.destroy()
        } catch (_: Exception) {
        }
        try {
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        private const val PHOTOS_DIR = "photos"
        private const val PHOTO_TTL_MS = 24L * 60L * 60L * 1000L
    }
}
