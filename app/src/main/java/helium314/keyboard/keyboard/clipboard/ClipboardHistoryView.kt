// SPDX-License-Identifier: GPL-3.0-only

package helium314.keyboard.keyboard.clipboard

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.content.Context
import android.content.SharedPreferences
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import androidx.recyclerview.widget.StaggeredGridLayoutManager
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardActionListener
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.keyboard.PointerTracker
import helium314.keyboard.keyboard.internal.KeyDrawParams
import helium314.keyboard.keyboard.internal.KeyVisualAttributes
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.ClipboardHistoryManager
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Constants
import helium314.keyboard.latin.database.ClipboardDao
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ResourceUtils
import helium314.keyboard.latin.utils.ToolbarKey
import helium314.keyboard.latin.utils.createToolbarKey
import helium314.keyboard.latin.utils.getCodeForToolbarKey
import helium314.keyboard.latin.utils.getCodeForToolbarKeyLongClick
import helium314.keyboard.latin.utils.getEnabledClipboardToolbarKeys
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.setToolbarButtonsActivatedStateOnPrefChange
import helium314.keyboard.clipboard.manager.ClipboardItem
import helium314.keyboard.clipboard.manager.ClipboardRepository
import helium314.keyboard.clipboard.manager.ClipboardRepositoryProvider
import helium314.keyboard.clipboard.manager.SnippetBrowser
import helium314.keyboard.clipboard.manager.SnippetBrowserFilter

@SuppressLint("CustomViewStyleable")
class ClipboardHistoryView @JvmOverloads constructor(
        context: Context,
        attrs: AttributeSet?,
        defStyle: Int = R.attr.clipboardHistoryViewStyle
) : LinearLayout(context, attrs, defStyle), View.OnClickListener,
    ClipboardDao.Listener, OnKeyEventListener,
    View.OnLongClickListener, SharedPreferences.OnSharedPreferenceChangeListener {

    private val clipboardLayoutParams = ClipboardLayoutParams(context)
    private val pinIconId: Int
    private val keyBackgroundId: Int

    private lateinit var clipboardRecyclerView: ClipboardHistoryRecyclerView
    private lateinit var placeholderView: TextView
    private val toolbarKeys = mutableListOf<ImageButton>()
    private lateinit var clipboardAdapter: ClipboardAdapter
    private lateinit var snippetAdapter: SnippetKeyboardAdapter
    private var repository: ClipboardRepository? = null
    private var snippetMode = false
    private var snippetFilter = SnippetBrowserFilter()
    private var snippetItems: List<ClipboardItem> = emptyList()
    private lateinit var browserSearch: EditText
    private lateinit var suggestionRow: LinearLayout
    private lateinit var suggestionScroll: HorizontalScrollView
    private var snippetFilterPopup: PopupWindow? = null

    lateinit var keyboardActionListener: KeyboardActionListener
    private lateinit var clipboardHistoryManager: ClipboardHistoryManager

    init {
        val clipboardViewAttr = context.obtainStyledAttributes(attrs,
                R.styleable.ClipboardHistoryView, defStyle, R.style.ClipboardHistoryView)
        pinIconId = clipboardViewAttr.getResourceId(R.styleable.ClipboardHistoryView_iconPinnedClip, 0)
        clipboardViewAttr.recycle()
        @SuppressLint("UseKtx") // suggestion does not work
        val keyboardViewAttr = context.obtainStyledAttributes(attrs, R.styleable.KeyboardView, defStyle, R.style.KeyboardView)
        keyBackgroundId = keyboardViewAttr.getResourceId(R.styleable.KeyboardView_keyBackground, 0)
        keyboardViewAttr.recycle()
        getEnabledClipboardToolbarKeys(context.prefs())
            .forEach { toolbarKeys.add(createToolbarKey(context, it)) }
        fitsSystemWindows = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val res = context.resources
        // The main keyboard expands to the entire this {@link KeyboardView}.
        val width = ResourceUtils.getKeyboardWidth(context, Settings.getValues()) + paddingLeft + paddingRight
        val height = ResourceUtils.getSecondaryKeyboardHeight(res, Settings.getValues()) + paddingTop + paddingBottom
        setMeasuredDimension(width, height)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initialize() { // needs to be delayed for access to ClipboardStrip, which is not a child of this view
        if (this::clipboardAdapter.isInitialized) return
        val colors = Settings.getValues().mColors
        clipboardAdapter = ClipboardAdapter(clipboardLayoutParams, this).apply {
            itemBackgroundId = keyBackgroundId
            pinnedIconResId = pinIconId
        }
        placeholderView = findViewById(R.id.clipboard_empty_view)
        clipboardRecyclerView = findViewById<ClipboardHistoryRecyclerView>(R.id.clipboard_list).apply {
            val colCount = resources.getInteger(R.integer.config_clipboard_keyboard_col_count)
            layoutManager = StaggeredGridLayoutManager(colCount, StaggeredGridLayoutManager.VERTICAL)
            @Suppress("deprecation") // "no cache" should be fine according to warning in https://developer.android.com/reference/android/view/ViewGroup#setPersistentDrawingCache(int)
            persistentDrawingCache = PERSISTENT_NO_CACHE
            clipboardLayoutParams.setListProperties(this)
            placeholderView = this@ClipboardHistoryView.placeholderView
        }
        snippetAdapter = SnippetKeyboardAdapter { id ->
            if (keyboardActionListener.onSnippetInput(id) && Settings.getValues().mAlphaAfterClipHistoryEntry) {
                keyboardActionListener.onCodeInput(KeyCode.ALPHA, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
            }
        }
        findViewById<Button>(R.id.snippet_browser_history).setOnClickListener { showHistory() }
        findViewById<Button>(R.id.snippet_browser_snippets).setOnClickListener { showSnippets() }
        findViewById<Button>(R.id.snippet_browser_filter).setOnClickListener { showSnippetFilter(it) }
        suggestionRow = findViewById(R.id.snippet_suggestions)
        suggestionScroll = findViewById(R.id.snippet_suggestions_scroll)
        browserSearch = findViewById<EditText>(R.id.snippet_browser_search).apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (snippetMode) { snippetFilter = snippetFilter.copy(query = s?.toString().orEmpty()); reloadSnippets() }
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
        }
        val clipboardStrip = KeyboardSwitcher.getInstance().clipboardStrip
        toolbarKeys.forEach {
            clipboardStrip.addView(it)
            it.setOnClickListener(this@ClipboardHistoryView)
            it.setOnLongClickListener(this@ClipboardHistoryView)
            colors.setColor(it, ColorType.TOOL_BAR_KEY)
            colors.setBackground(it, ColorType.STRIP_BACKGROUND)
        }
    }

    private fun setupClipKey(params: KeyDrawParams) {
        clipboardAdapter.apply {
            itemBackgroundId = keyBackgroundId
            itemTypeFace = params.mTypeface
            itemTextColor = params.mTextColor
            itemTextSize = params.mLabelSize.toFloat()
        }
    }

    private fun setupToolbarKeys() {
        // set layout params
        val toolbarKeyLayoutParams = LayoutParams(resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_edge_key_width), LayoutParams.MATCH_PARENT)
        toolbarKeys.forEach { it.layoutParams = toolbarKeyLayoutParams }
    }

    private fun setupBottomRowKeyboard(editorInfo: EditorInfo, listener: KeyboardActionListener) {
        val keyboardView = findViewById<MainKeyboardView>(R.id.bottom_row_keyboard)
        keyboardView.setKeyboardActionListener(listener)
        PointerTracker.switchTo(keyboardView)
        val kls = KeyboardLayoutSet.Builder.buildEmojiClipBottomRow(context, editorInfo)
        val keyboard = kls.getKeyboard(KeyboardElement.CLIPBOARD_BOTTOM_ROW)
        keyboardView.setKeyboard(keyboard)
    }

    fun setHardwareAcceleratedDrawingEnabled(enabled: Boolean) {
        if (!enabled) return
        // TODO: Should use LAYER_TYPE_SOFTWARE when hardware acceleration is off?
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun startClipboardHistory(
            historyManager: ClipboardHistoryManager,
            keyVisualAttr: KeyVisualAttributes?,
            editorInfo: EditorInfo,
            keyboardActionListener: KeyboardActionListener
    ) {
        clipboardHistoryManager = historyManager
        initialize()
        setupToolbarKeys()
        historyManager.prepareClipboardHistory()
        historyManager.setHistoryChangeListener(this)
        clipboardAdapter.clipboardHistoryManager = historyManager
        repository?.close()
        repository = runCatching { ClipboardRepositoryProvider.open(context) }.getOrNull()
        snippetMode = false
        browserSearch.setText("")

        val params = KeyDrawParams()
        params.updateParams(clipboardLayoutParams.bottomRowKeyboardHeight, keyVisualAttr)
        val settings = Settings.getInstance()
        KeyboardTypeface.customTypeface()?.let { params.mTypeface = it }
        setupClipKey(params)
        setupBottomRowKeyboard(editorInfo, keyboardActionListener)

        placeholderView.apply {
            KeyboardTypeface.applyToTextView(this)
            setTextColor(params.mTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, params.mLabelSize.toFloat() * 2)
        }
        clipboardRecyclerView.apply {
            adapter = clipboardAdapter
            val keyboardWidth = ResourceUtils.getKeyboardWidth(context, settings.current)
            layoutParams.width = keyboardWidth
            // new ClipboardLayoutParams means ClipboardAdapter has wrong gaps, but that's ok (only relevant when resizing floating keyboard)
            ClipboardLayoutParams(context).setListProperties(this)

            // set side padding
            val keyboardAttr = context.obtainStyledAttributes(
                null, R.styleable.Keyboard, R.attr.keyboardStyle, R.style.Keyboard)
            val leftPadding = (keyboardAttr.getFraction(R.styleable.Keyboard_keyboardLeftPadding,
                keyboardWidth, keyboardWidth, 0f)
                    * settings.current.mSidePaddingScale).toInt()
            val rightPadding =  (keyboardAttr.getFraction(R.styleable.Keyboard_keyboardRightPadding,
                keyboardWidth, keyboardWidth, 0f)
                    * settings.current.mSidePaddingScale).toInt()
            keyboardAttr.recycle()
            setPadding(leftPadding, paddingTop, rightPadding, paddingBottom)
        }

        // absurd workaround so Android sets the correct color from stateList (depending on "activated")
        toolbarKeys.forEach { it.isEnabled = false; it.isEnabled = true }
    }

    fun stopClipboardHistory() {
        if (!this::clipboardAdapter.isInitialized) return
        dismissSnippetFilterPopup()
        clipboardRecyclerView.adapter = null
        clipboardHistoryManager.setHistoryChangeListener(null)
        clipboardAdapter.clipboardHistoryManager = null
        repository?.close(); repository = null
        snippetMode = false
        suggestionRow.removeAllViews(); suggestionScroll.visibility = View.GONE
    }

    override fun onDetachedFromWindow() {
        dismissSnippetFilterPopup()
        super.onDetachedFromWindow()
    }

    override fun onClick(view: View) {
        val tag = view.tag
        if (tag is ToolbarKey) {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_PRESS)
            val code = getCodeForToolbarKey(tag)
            if (code != KeyCode.UNSPECIFIED) {
                keyboardActionListener.onCodeInput(code, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
                return
            }
        }
    }

    override fun onLongClick(view: View): Boolean {
        val tag = view.tag
        if (tag is ToolbarKey) {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, this, HapticEvent.KEY_LONG_PRESS)
            val longClickCode = getCodeForToolbarKeyLongClick(tag)
            if (longClickCode != KeyCode.UNSPECIFIED) {
                keyboardActionListener.onCodeInput(
                    longClickCode,
                    Constants.NOT_A_COORDINATE,
                    Constants.NOT_A_COORDINATE,
                    false
                )
            }
            return true
        }
        return false
    }

    override fun onKeyDown(clipId: Long) {
        keyboardActionListener.onPressKey(KeyCode.NOT_SPECIFIED, 0, 1, HapticEvent.KEY_PRESS)
    }

    override fun onKeyUp(clipId: Long) {
        val clipContent = clipboardHistoryManager.getHistoryEntryContent(clipId)
        if (clipContent?.filename != null) keyboardActionListener.onContent(clipContent.getContentInfo(context))
        else keyboardActionListener.onTextInput(clipContent?.text)
        keyboardActionListener.onReleaseKey(KeyCode.NOT_SPECIFIED, false)
        if (Settings.getValues().mAlphaAfterClipHistoryEntry)
            keyboardActionListener.onCodeInput(KeyCode.ALPHA, Constants.NOT_A_COORDINATE, Constants.NOT_A_COORDINATE, false)
    }

    override fun onClipInserted(position: Int) {
        clipboardAdapter.notifyItemInserted(position)
        clipboardRecyclerView.smoothScrollToPosition(position)
    }

    override fun onClipsRemoved(position: Int, count: Int) {
        clipboardAdapter.notifyItemRangeRemoved(position, count)
    }

    override fun onClipMoved(oldPosition: Int, newPosition: Int) {
        clipboardAdapter.notifyItemMoved(oldPosition, newPosition)
        clipboardAdapter.notifyItemChanged(newPosition)
        if (newPosition < oldPosition) clipboardRecyclerView.smoothScrollToPosition(newPosition)
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        setToolbarButtonsActivatedStateOnPrefChange(KeyboardSwitcher.getInstance().clipboardStrip, key)

        // The setting can only be changed from a settings screen, but adding it to this listener seems necessary: https://github.com/HeliBorg/HeliBoard/pull/1903#issuecomment-3478424606
        if (::clipboardHistoryManager.isInitialized && key == Settings.PREF_CLIPBOARD_HISTORY_PINNED_FIRST) {
            // Ensure settings are reloaded first
            Settings.getInstance().onSharedPreferenceChanged(prefs, key)
            clipboardHistoryManager.sortHistoryEntries()
            clipboardAdapter.notifyDataSetChanged()
        }
    }

    private fun showHistory() {
        snippetMode = false
        suggestionRow.removeAllViews(); suggestionScroll.visibility = View.GONE
        placeholderView.setText(R.string.clipboard_browser_empty)
        clipboardRecyclerView.adapter = clipboardAdapter
    }

    private fun showSnippets() {
        snippetMode = true
        placeholderView.setText(R.string.clipboard_browser_empty_snippets)
        clipboardRecyclerView.adapter = snippetAdapter
        reloadSnippets()
    }

    private fun reloadSnippets() {
        val repo = repository ?: return
        snippetItems = runCatching { SnippetBrowser.load(repo, snippetFilter) }.getOrDefault(emptyList())
        snippetAdapter.items = snippetItems
        renderSuggestions()
    }

    private fun renderSuggestions() {
        suggestionRow.removeAllViews()
        val suggestions = SnippetBrowser.shortcutSuggestions(snippetItems, browserSearch.text.toString())
        suggestions.forEach { item ->
            suggestionRow.addView(Button(context).apply {
                text = item.shortcut ?: item.title
                contentDescription = context.getString(R.string.clipboard_browser_suggestion_description, text)
                setOnClickListener { keyboardActionListener.onSnippetInput(item.id) }
            })
        }
        suggestionScroll.visibility = if (suggestions.isEmpty()) View.GONE else View.VISIBLE
    }

    /** One reviewed filter at a time keeps the compact keyboard browser usable on narrow phones. */
    private fun showSnippetFilter(anchor: View) {
        val repo = repository ?: return
        val categories = runCatching { repo.categories() }.getOrDefault(emptyList())
        val tags = snippetItems.flatMap { it.tags }.distinct().sorted().take(30)
        val colors = snippetItems.mapNotNull { it.color }.distinct().take(12)
        val labels = buildList {
            add(context.getString(R.string.root_clipboard_all))
            add(context.getString(R.string.clipboard_tab_favorites))
            add(context.getString(R.string.clipboard_sort_recent))
            categories.forEach { add(context.getString(R.string.clipboard_browser_folder_filter, it.name)) }
            tags.forEach { add(context.getString(R.string.clipboard_browser_tag_filter, it)) }
            colors.forEachIndexed { index, _ -> add(context.getString(R.string.clipboard_color_choice, index + 1)) }
        }
        dismissSnippetFilterPopup()
        if (!anchor.isAttachedToWindow || anchor.windowToken == null) return

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val popupWidth = maxOf(anchor.width, dp(260))
            .coerceAtMost(resources.displayMetrics.widthPixels - dp(24))
            .coerceAtLeast(dp(200))
        val popupHeight = minOf(dp(320), (resources.displayMetrics.heightPixels * 0.45f).toInt())
        val listView = ListView(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, labels)
            isVerticalScrollBarEnabled = true
        }
        val popup = PopupWindow(listView, popupWidth, popupHeight, true).apply {
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
        }
        listView.setOnItemClickListener { _, _, selected, _ ->
            snippetFilter = when {
                selected == 0 -> SnippetBrowserFilter(query = browserSearch.text.toString())
                selected == 1 -> SnippetBrowserFilter(query = browserSearch.text.toString(), favoritesOnly = true)
                selected == 2 -> SnippetBrowserFilter(query = browserSearch.text.toString(), recentOnly = true)
                selected < 3 + categories.size -> SnippetBrowserFilter(query = browserSearch.text.toString(), categoryId = categories[selected - 3].id)
                selected < 3 + categories.size + tags.size -> SnippetBrowserFilter(query = browserSearch.text.toString(), tags = setOf(tags[selected - 3 - categories.size]))
                else -> SnippetBrowserFilter(query = browserSearch.text.toString(), color = colors[selected - 3 - categories.size - tags.size])
            }
            popup.dismiss()
            reloadSnippets()
        }
        snippetFilterPopup = popup
        popup.setOnDismissListener { if (snippetFilterPopup === popup) snippetFilterPopup = null }
        runCatching { popup.showAsDropDown(anchor) }
            .onFailure {
                popup.dismiss()
                if (snippetFilterPopup === popup) snippetFilterPopup = null
            }
    }

    private fun dismissSnippetFilterPopup() {
        snippetFilterPopup?.dismiss()
        snippetFilterPopup = null
    }
}
