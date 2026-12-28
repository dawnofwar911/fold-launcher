package app.lawnchair.smartspace.glance

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Fold Launcher: asks for one runtime permission with the system dialog and finishes with
 * RESULT_OK once it is granted. If Android won't show the dialog any more (denied twice), it opens
 * the app's settings page instead. Used by Glance sources' startSetup so the source sees the real
 * answer before it decides whether setup is done.
 */
class PermissionRequestActivity : ComponentActivity() {

    private lateinit var permission: String

    private val request = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(permission)) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", packageName, null)),
                )
            }
        }
        setResult(if (granted) Activity.RESULT_OK else Activity.RESULT_CANCELED)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        permission = intent.getStringExtra(EXTRA_PERMISSION) ?: run {
            finish()
            return
        }
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            setResult(Activity.RESULT_OK)
            finish()
            return
        }
        if (savedInstanceState == null) request.launch(permission)
    }

    companion object {
        private const val EXTRA_PERMISSION = "permission"

        fun intent(context: Context, permission: String): Intent =
            Intent(context, PermissionRequestActivity::class.java).putExtra(EXTRA_PERMISSION, permission)
    }
}
