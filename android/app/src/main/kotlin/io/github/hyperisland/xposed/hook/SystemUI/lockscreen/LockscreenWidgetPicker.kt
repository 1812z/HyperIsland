package io.github.hyperisland.xposed.hook.SystemUI.lockscreen

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams
import android.widget.ImageView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.view.inputmethod.InputMethodManager
import java.util.ArrayList
import kotlin.math.roundToInt

internal class LockscreenWidgetPicker(
    private val page: FrameLayout,
    private val appWidgetManager: AppWidgetManager,
    private val widgetsReady: () -> Boolean,
    private val addWidget: (AppWidgetProviderInfo) -> Unit,
    private val dp: (Float) -> Int,
    private val isDarkMode: () -> Boolean,
    private val primaryTextColor: () -> Int,
    private val secondaryTextColor: () -> Int,
    private val roundedBackground: (Int, Float) -> GradientDrawable,
    private val circle: (Int) -> GradientDrawable,
) {
    private val context: Context get() = page.context
    private val resources get() = page.resources
    val isVisible: Boolean get() = picker != null

    private var picker: View? = null

    private var pickerProviders: List<AppWidgetProviderInfo> = emptyList()
    private val pickerRows = ArrayList<Pair<AppWidgetProviderInfo, View>>()
    private var pickerList: LinearLayout? = null
    private var pickerSearch: EditText? = null
    private var pickerQuery = ""
    private var pickerPackage: String? = null
    private val pickerAppRows = ArrayList<View>()
    private var imeWindowState: Pair<Int, Int>? = null

    // ── Widget picker ─────────────────────────────────────────────────────────

    fun showPicker() {
        if (picker != null || !widgetsReady()) return
        val providers = runCatching { appWidgetManager.installedProviders }
            .getOrDefault(emptyList())
            .filter { it.provider != null }
            .sortedBy { it.provider?.packageName.orEmpty() }
        val overlay = buildPickerOverlay(providers)
        picker = overlay
        page.addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        renderPickerRows()
        pickerSearch?.let { search ->
            search.requestFocus()
            search.postDelayed({
                prepareImeWindow(search)
                val inputMethodManager = context.getSystemService(InputMethodManager::class.java)
                inputMethodManager?.restartInput(search)
                inputMethodManager?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
            }, 320L)
            search.setOnClickListener {
                search.requestFocus()
                search.postDelayed({
                    prepareImeWindow(search)
                    val inputMethodManager = context.getSystemService(InputMethodManager::class.java)
                    inputMethodManager?.restartInput(search)
                    inputMethodManager?.showSoftInput(search, InputMethodManager.SHOW_IMPLICIT)
                }, 80L)
            }
        }
    }

    private fun prepareImeWindow(view: View) {
        val root = view.rootView
        view.requestFocus()
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return
        val original = imeWindowState
        if (original == null) {
            imeWindowState = params.flags to params.softInputMode
        }
        // Numeric PIN keyguard keeps the shade window not-focusable. Clear both flags that
        // prevent an IME target, then commit the change to WindowManager (mutating the copy
        // returned by getLayoutParams() alone is not enough).
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        runCatching {
            context.getSystemService(WindowManager::class.java)?.updateViewLayout(root, params)
        }
    }

    private fun dismissPicker() {
        pickerSearch?.let { search ->
            context.getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(search.windowToken, 0)
        }
        restoreImeWindow()
        picker?.let(page::removeView)
        picker = null
        pickerProviders = emptyList()
        pickerRows.clear()
        pickerList = null
        pickerSearch = null
        pickerQuery = ""
        pickerPackage = null
        pickerAppRows.clear()
    }

    fun restoreImeWindow() {
        val state = imeWindowState ?: return
        val root = page.rootView
        val params = root.layoutParams as? WindowManager.LayoutParams ?: run {
            imeWindowState = null
            return
        }
        params.flags = state.first
        params.softInputMode = state.second
        runCatching {
            context.getSystemService(WindowManager::class.java)?.updateViewLayout(root, params)
        }
        imeWindowState = null
    }

    private fun buildPickerOverlay(providers: List<AppWidgetProviderInfo>): View {
        val overlay = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(if (isDarkMode()) DARK_PICKER_BACKGROUND else LIGHT_PICKER_BACKGROUND)
                cornerRadii = floatArrayOf(
                    0f, 0f,
                    dp(26f).toFloat(), dp(26f).toFloat(),
                    dp(26f).toFloat(), dp(26f).toFloat(),
                    0f, 0f,
                )
            }
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The picker is attached below the status-bar area of the keyguard window.
            // Keep a larger top inset so the title/buttons never sit under status icons.
            setPadding(dp(16f), dp(52f), dp(16f), dp(10f))
        }
        val backButton = TextView(context).apply {
            text = "‹"
            contentDescription = "返回"
            setTextColor(primaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            gravity = Gravity.CENTER
            background = circle(Color.argb(46, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f)).apply {
                marginEnd = dp(12f)
            }
            setOnClickListener {
                if (pickerPackage == null) {
                    dismissPicker()
                } else {
                    pickerPackage = null
                    pickerQuery = ""
                    pickerSearch?.setText("")
                    renderPickerRows()
                    (picker?.findViewWithTag<View>("picker-title") as? TextView)?.text = PICKER_TITLE
                }
            }
        }
        val title = TextView(context).apply {
            text = PICKER_TITLE
            tag = "picker-title"
            setTextColor(primaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val closeButton = TextView(context).apply {
            text = "×"
            contentDescription = "退出添加小组件"
            setTextColor(primaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER
            background = circle(Color.argb(46, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
            setOnClickListener { dismissPicker() }
        }
        header.addView(backButton)
        header.addView(title)
        header.addView(closeButton)
        container.addView(header)

        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        pickerList = list
        pickerProviders = providers
        pickerRows.clear()
        pickerAppRows.clear()
        val search = EditText(context).apply {
            hint = PICKER_SEARCH_HINT
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            setSingleLine(true)
            isFocusable = true
            isFocusableInTouchMode = true
            showSoftInputOnFocus = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(18f), 0, dp(18f), 0)
            background = roundedBackground(
                if (isDarkMode()) Color.argb(34, 255, 255, 255) else Color.argb(28, 0, 0, 0),
                dp(18f).toFloat(),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46f),
            ).apply { setMargins(dp(16f), 0, dp(16f), dp(12f)) }
        }
        pickerSearch = search
        container.addView(search)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                pickerQuery = s?.toString().orEmpty()
                filterPickerRows(pickerQuery)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        container.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        overlay.addView(
            container,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        return overlay
    }

    /** Rebuilds the sheet body when switching between application and widget pages. */
    private fun renderPickerRows() {
        val list = pickerList ?: return
        list.removeAllViews()
        pickerRows.clear()
        pickerAppRows.clear()
        if (pickerPackage == null) {
            pickerProviders.groupBy { it.provider?.packageName.orEmpty() }
                .toSortedMap()
                .forEach { (packageName, providers) ->
                    val row = buildPickerAppRow(packageName, providers.size)
                    pickerAppRows += row
                    list.addView(row)
                }
            if (pickerProviders.isEmpty()) list.addView(pickerEmptyView())
        } else {
            val providers = pickerProviders.filter { it.provider?.packageName == pickerPackage }
            providers.forEach { info ->
                val row = buildPickerRow(info)
                pickerRows += info to row
                list.addView(row)
            }
            if (providers.isEmpty()) list.addView(pickerEmptyView())
        }
        filterPickerRows(pickerQuery)
    }

    private fun pickerEmptyView(): View = TextView(context).apply {
        text = PICKER_EMPTY
        setTextColor(secondaryTextColor())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
        setPadding(dp(24f), dp(60f), dp(24f), dp(60f))
    }

    private fun pickerPackageLabel(packageName: String): String = runCatching {
        context.packageManager.getApplicationLabel(
            context.packageManager.getApplicationInfo(packageName, 0),
        ).toString()
    }.getOrDefault(packageName)

    private fun buildPickerAppRow(packageName: String, count: Int): View {
        val row = LinearLayout(context).apply {
            tag = packageName
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            isClickable = true
            setOnClickListener {
                pickerPackage = packageName
                pickerSearch?.setText("")
                renderPickerRows()
                (picker?.findViewWithTag<View>("picker-title") as? TextView)?.text =
                    pickerPackageLabel(packageName)
            }
        }
        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(14f) }
            runCatching {
                setImageDrawable(context.packageManager.getApplicationIcon(packageName))
            }
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = pickerPackageLabel(packageName)
                setTextColor(primaryTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            })
            addView(TextView(context).apply {
                text = "共 $count 个小组件"
                setTextColor(secondaryTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            })
        }
        row.addView(icon)
        row.addView(labels)
        row.addView(TextView(context).apply {
            text = "›"
            setTextColor(secondaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            gravity = Gravity.CENTER
        })
        return row
    }

    private fun filterPickerRows(query: String) {
        val normalized = query.trim().lowercase()
        if (pickerPackage == null) {
            pickerAppRows.forEach { row ->
                val packageName = row.tag?.toString().orEmpty()
                row.visibility = if (
                    normalized.isEmpty() ||
                        pickerPackageLabel(packageName).lowercase().contains(normalized) ||
                        packageName.lowercase().contains(normalized)
                ) View.VISIBLE else View.GONE
            }
            return
        }
        pickerRows.forEach { (info, row) ->
            row.visibility = if (matchesPickerQuery(info, normalized)) View.VISIBLE else View.GONE
        }
    }

    private fun matchesPickerQuery(info: AppWidgetProviderInfo, query: String): Boolean {
        val normalized = query.trim().lowercase()
        if (normalized.isEmpty()) return true
        val label = runCatching { info.loadLabel(context.packageManager).toString() }
            .getOrDefault(info.provider?.packageName.orEmpty())
        return label.lowercase().contains(normalized) ||
            info.provider?.packageName.orEmpty().lowercase().contains(normalized)
    }

    private fun buildPickerRow(info: AppWidgetProviderInfo): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(12f), dp(18f), dp(12f))
            isClickable = true
            setOnClickListener {
                dismissPicker()
                addWidget(info)
            }
        }
        val heading = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(14f) }
            runCatching {
                setImageDrawable(info.loadIcon(context, resources.displayMetrics.densityDpi))
            }
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = runCatching { info.loadLabel(context.packageManager).toString() }
                    .getOrDefault(info.provider?.packageName.orEmpty())
                setTextColor(primaryTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            })
            addView(TextView(context).apply {
                text = "${info.minWidth} × ${info.minHeight}"
                setTextColor(secondaryTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            })
        }
        heading.addView(icon)
        heading.addView(labels)
        heading.addView(TextView(context).apply {
            text = "›"
            setTextColor(secondaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            gravity = Gravity.CENTER
        })
        row.addView(heading)

        val preview = runCatching {
            info.loadPreviewImage(context, resources.displayMetrics.densityDpi)
        }.getOrNull()
        val previewHeight = if (preview != null && preview.intrinsicWidth > 0 &&
            preview.intrinsicHeight > 0
        ) {
            (resources.displayMetrics.widthPixels.toFloat() *
                preview.intrinsicHeight / preview.intrinsicWidth)
                .roundToInt().coerceIn(dp(120f), dp(220f))
        } else {
            dp(136f)
        }
        val previewCard = FrameLayout(context).apply {
            background = roundedBackground(
                if (isDarkMode()) Color.argb(34, 255, 255, 255)
                else Color.argb(23, 0, 0, 0),
                dp(18f).toFloat(),
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                previewHeight,
            ).apply { topMargin = dp(12f) }
            setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
        }
        if (preview != null) {
            previewCard.addView(ImageView(context).apply {
                setImageDrawable(preview)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "小组件预览"
            }, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        } else {
            previewCard.addView(TextView(context).apply {
                text = "此小组件未提供预览"
                setTextColor(secondaryTextColor())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ))
        }
        row.addView(previewCard)
        return row
    }

    private companion object {
            private const val PICKER_TITLE = "添加小组件"
            private const val PICKER_SEARCH_HINT = "搜索小组件"
            private const val PICKER_EMPTY = "没有可添加的小组件"
            private val DARK_PICKER_BACKGROUND = Color.argb(250, 12, 12, 16)
            private val LIGHT_PICKER_BACKGROUND = Color.argb(250, 248, 248, 250)
    }
}
