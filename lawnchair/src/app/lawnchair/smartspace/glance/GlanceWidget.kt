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
import android.view.View
import android.view.ViewGroup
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
 * Origami: Enhanced Glance as a built-in, in-process custom widget, used by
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

    /**
     * Holds the live Glance inside the widget host. The host (AppWidgetHostView) only knows
     * RemoteViews: whenever it is asked to refresh a widget it has no RemoteViews for, or a child
     * throws while laying out, it adds its "Can't load widget" view. This frame removes any view
     * the host adds beside it, and catches its own child's measure/layout errors so the host never
     * sees them, showing the error text instead.
     */
    private class Frame(context: Context) : FrameLayout(context) {
        private var failed = false

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            (parent as? ViewGroup)?.let { host ->
                removeStrays(host)
                host.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(p: View, child: View) {
                        if (child !== this@Frame) host.post { removeStrays(host) }
                    }
                    override fun onChildViewRemoved(p: View, child: View) = Unit
                })
            }
            if (childCount > 0) return
            val prefs = PreferenceManager2.INSTANCE.get(context)
            val mode = prefs.smartspaceMode.firstCached(prefs).takeIf { it.isAvailable(context) }
                ?: LawnchairSmartspace
            val view = try {
                LayoutInflater.from(context).inflate(mode.layoutResourceId, this, false)
            } catch (e: RuntimeException) {
                errorView(e)
            }
            // The host widget view handles long-press (drag, resize, remove).
            (view as? SmartspaceViewContainer)?.hostedAsWidget = true
            addView(view, MATCH_PARENT, MATCH_PARENT)
        }

        private fun removeStrays(host: ViewGroup) {
            for (i in host.childCount - 1 downTo 0) {
                val child = host.getChildAt(i)
                if (child !== this) host.removeViewAt(i)
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            try {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            } catch (e: RuntimeException) {
                fail(e)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            try {
                super.onLayout(changed, left, top, right, bottom)
            } catch (e: RuntimeException) {
                fail(e)
                super.onLayout(changed, left, top, right, bottom)
            }
        }

        private fun fail(e: RuntimeException) {
            if (failed) throw e
            failed = true
            removeAllViews()
            addView(errorView(e), MATCH_PARENT, MATCH_PARENT)
        }

        private fun errorView(e: Throwable): View {
            Log.e("GlanceWidget", "Glance widget failed", e)
            val where = e.stackTrace.firstOrNull { it.className.startsWith("app.lawnchair") }
                ?: e.stackTrace.firstOrNull()
            return TextView(context).apply {
                text = "Glance error: ${e.javaClass.simpleName}: ${e.message} at ${where?.className?.substringAfterLast('.')}.${where?.methodName}:${where?.lineNumber}"
                textSize = 11f
            }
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

        /**
         * Full width x 1 row by default (2 rows with "Glance height: 2 rows"); can shrink to 2
         * columns and 1 row, and grow to the whole page.
         */
        override fun initSpans(context: Context, idp: InvariantDeviceProfile) {
            // Fold: Glance height; DIY fine grid spans in sub-cells
            val m = idp.foldGridMultiplier.coerceAtLeast(1)
            spanX = idp.numColumns
            spanY = GlancePlacement.rows(context, idp.logicalRows) * m
            minSpanX = minOf(2 * m, idp.numColumns)
            minSpanY = m
            // Origami: separate layouts (M2), up to the whole wide inner page (inv's grid while off)
            val largest = app.lawnchair.layouts.SeparateLayouts.largestHomeGrid(context, idp)
            maxSpanX = largest[0]
            maxSpanY = largest[1]
            mIsMinSizeFulfilled = true
        }
    }
}
