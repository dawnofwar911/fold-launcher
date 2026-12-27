package app.lawnchair.smartspace.glance.googlehome

import android.annotation.SuppressLint
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.provider.GoogleHomeTimerProvider
import com.android.launcher3.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fold Launcher: signs in to Google for speaker timers, the way glocaltokens documents it.
 *
 * Google's own sign-in page (accounts.google.com/EmbeddedSetup) runs in a WebView; once it sets
 * the `oauth_token` cookie, that one-time cookie is exchanged for a master token and the WebView's
 * cookies and storage are wiped. The password never touches the launcher.
 *
 * Also asks for Android 17's local network ("Nearby devices") permission the speakers need.
 */
class GoogleHomeSignInActivity : ComponentActivity() {

    private var webView: WebView? = null
    private lateinit var status: TextView
    private lateinit var progress: View
    private var exchanging = false

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        finishSignedIn()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.google_home_speakers)
        val root = FrameLayout(this)
        val waiting = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            addView(ProgressBar(context), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            status = TextView(context).apply {
                setText(R.string.google_home_signing_in)
                gravity = Gravity.CENTER
                setPadding(48, 32, 48, 0)
            }
            addView(status, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        progress = waiting
        root.addView(waiting, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        if (GoogleHomeCredentials.get(this).signedIn.value) {
            askForLocalNetwork()
            return
        }
        root.addView(createWebView(), 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies(null)
        cookies.setAcceptCookie(true)
        val view = WebView(this)
        cookies.setAcceptThirdPartyCookies(view, true)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            // Google refuses sign-in in what it can tell is an embedded WebView.
            userAgentString = userAgentString
                .replace("; wv", "")
                .replace(Regex("""Version/\S+\s"""), "")
        }
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                checkForToken()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                checkForToken()
            }
        }
        view.loadUrl(EMBEDDED_SETUP_URL)
        webView = view
        return view
    }

    private fun checkForToken() {
        if (exchanging) return
        val cookie = CookieManager.getInstance().getCookie(ACCOUNTS_URL) ?: return
        val oauthToken = cookie.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$OAUTH_COOKIE=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotEmpty() }
            ?: return
        exchanging = true
        webView?.visibility = View.GONE
        progress.visibility = View.VISIBLE
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val androidId = GoogleHomeCredentials.newAndroidId()
                    val master = GoogleAuth.exchangeToken(oauthToken, androidId)
                    GoogleHomeCredentials.get(this@GoogleHomeSignInActivity)
                        .save(GoogleHomeCredentials.Account(master.token, androidId, master.email))
                }.onFailure {
                    Log.d(TAG, "Google Home sign-in failed: ${it.javaClass.simpleName}")
                }.isSuccess
            }
            wipeWebState()
            if (!ok) {
                Toast.makeText(this@GoogleHomeSignInActivity, R.string.google_home_sign_in_failed, Toast.LENGTH_LONG).show()
                setResult(RESULT_CANCELED)
                finish()
                return@launch
            }
            status.setText(R.string.google_home_finding_speakers)
            GoogleHomeTimers.get(this@GoogleHomeSignInActivity).prefetch()
            askForLocalNetwork()
        }
    }

    private fun askForLocalNetwork() {
        if (GoogleHomeTimerProvider.hasLocalNetworkPermission(this)) {
            finishSignedIn()
        } else {
            permissionRequest.launch(GoogleHomeTimerProvider.PERMISSION_LOCAL_NETWORK)
        }
    }

    private fun finishSignedIn() {
        if (!GoogleHomeCredentials.get(this).signedIn.value) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        lifecycleScope.launch {
            PreferenceManager2.getInstance(this@GoogleHomeSignInActivity).smartspaceGoogleHomeTimers.set(true)
            Toast.makeText(this@GoogleHomeSignInActivity, R.string.google_home_signed_in_toast, Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        }
    }

    private fun wipeWebState() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        webView?.apply {
            clearCache(true)
            clearHistory()
            clearFormData()
        }
    }

    override fun onDestroy() {
        if (!exchanging) wipeWebState()
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "GoogleHomeSignIn"
        private const val EMBEDDED_SETUP_URL = "https://accounts.google.com/EmbeddedSetup"
        private const val ACCOUNTS_URL = "https://accounts.google.com"
        private const val OAUTH_COOKIE = "oauth_token"
    }
}
