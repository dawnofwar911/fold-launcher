package app.lawnchair.smartspace.glance

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Parcel
import android.os.Process
import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.TextView
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.SmartspaceAppWidgetProvider
import app.lawnchair.smartspace.SmartspaceViewContainer
import app.lawnchair.smartspace.model.LawnchairSmartspace
import com.android.launcher3.BuildConfig
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo.CLS_CUSTOM_WIDGET_PREFIX
import com.android.launcher3.widget.custom.CustomAppWidgetProviderInfo
import com.android.systemui.plugins.CustomWidgetPlugin

/**
 * Fold Launcher: At a Glance as a built-in, in-process custom widget, used by
 * [GlancePlacement.FREE]. CustomWidgetManager registers it without a plugin; its view is the same
 * smartspace layout the pinned Glance uses, so every provider and animation works unchanged.
 */
object GlanceWidget : CustomWidgetPlugin {

    @JvmField
    val COMPONENT = ComponentName(BuildConfig.APPLICATION_ID, CLS_CUSTOM_WIDGET_PREFIX + "glance")

    @JvmStatic
    fun isGlance(info: ItemInfo?): Boolean =
        info is LauncherAppWidgetInfo && COMPONENT == info.providerName

    /**
     * Builds the widget's provider info from our own (picker-hidden) At a Glance AppWidget, so it
     * carries our package, icon and user. Returns null if the system can't list it yet.
     */
    @JvmStatic
    fun createProviderInfo(context: Context, appWidgetManager: AppWidgetManager): CustomAppWidgetProviderInfo? {
        val source = try {
            appWidgetManager.getInstalledProvidersForPackage(context.packageName, Process.myUserHandle())
                .firstOrNull { it.provider == SmartspaceAppWidgetProvider.componentName }
        } catch (e: RuntimeException) {
            null
        } ?: return null
        val parcel = Parcel.obtain()
        return try {
            source.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Info(parcel, context.getString(R.string.smartspace_widget))
        } finally {
            parcel.recycle()
        }
    }

    override fun onViewCreated(parent: AppWidgetHostView) {
        // The host may be created on the workspace-inflation thread; the live Glance must be
        // built on the main thread, so it is inflated once the frame is attached.
        parent.addView(Frame(parent.context), MATCH_PARENT, MATCH_PARENT)
    }

    private class Frame(context: Context) : FrameLayout(context) {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (childCount > 0) return
            val prefs = PreferenceManager2.INSTANCE.get(context)
            val mode = prefs.smartspaceMode.firstCached(prefs).takeIf { it.isAvailable(context) }
                ?: LawnchairSmartspace
            val view = try {
                LayoutInflater.from(context).inflate(mode.layoutResourceId, this, false)
            } catch (e: RuntimeException) {
                Log.e("GlanceWidget", "Couldn't inflate the Glance", e)
                TextView(context).apply { text = "Glance error: ${e.javaClass.simpleName}: ${e.message}" }
            }
            // The host widget view handles long-press (drag, resize, remove).
            (view as? SmartspaceViewContainer)?.hostedAsWidget = true
            addView(view, MATCH_PARENT, MATCH_PARENT)
        }
    }

    private class Info(parcel: Parcel, label: String) : CustomAppWidgetProviderInfo(parcel, false) {
        init {
            provider = COMPONENT
            this.label = label
            configure = null
            initialLayout = 0
            resizeMode = AppWidgetProviderInfo.RESIZE_HORIZONTAL or AppWidgetProviderInfo.RESIZE_VERTICAL
            widgetFeatures = widgetFeatures and
                (AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER or
                    AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE).inv()
        }

        /** Full width x 1 row by default; can shrink to 2 columns and grow to the whole page. */
        override fun initSpans(context: Context, idp: InvariantDeviceProfile) {
            spanX = idp.numColumns
            spanY = 1
            minSpanX = minOf(2, idp.numColumns)
            minSpanY = 1
            maxSpanX = idp.numColumns
            maxSpanY = idp.numRows
            mIsMinSizeFulfilled = true
        }
    }
}
