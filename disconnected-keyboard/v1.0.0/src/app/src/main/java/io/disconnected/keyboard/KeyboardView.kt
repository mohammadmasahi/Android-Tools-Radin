package io.disconnected.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class EnterIcon { RETURN, NEXT, SEARCH, DONE, GO, SEND }

internal class KeyboardView(
    context: Context,
    private val onKey: (KeySpec) -> Unit = {},
    private val onLongKey: (KeySpec) -> Boolean = { false },
    private val onPress: (Int?) -> Unit = {},
    private val onPaste: () -> Unit = {},
    private val onSuggestion: (String) -> Unit = {}
) : LinearLayout(context) {
    private val suggestionRow = LinearLayout(context)
    private val words = LinearLayout(context)
    private val completions = List(3) { KeyTile(context) }
    private val pasteButton = KeyTile(context)
    private val keysPanel = LinearLayout(context)
    private val tiles = mutableListOf<Pair<KeySpec, KeyTile>>()
    private var style = Appearance()
    private var options = Options()
    private var language = Language.FA
    private var rows: KeyRows = emptyList()
    private var enter = EnterIcon.RETURN
    private var shifted = false
    private var locked = false

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        setPadding(dp(3), dp(1), dp(3), dp(3))

        suggestionRow.gravity = Gravity.CENTER_VERTICAL
        words.gravity = Gravity.CENTER_VERTICAL
        completions.forEachIndexed { index, tile ->
            words.addView(tile, LayoutParams(0, dp(36), 1f))
            tile.whenPressed = { onPress(options.suggestionHaptics[index]) }
            tile.setOnClickListener {
                if (tile.text.isNotEmpty()) onSuggestion(tile.text.toString())
            }
        }
        suggestionRow.addView(words, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        pasteButton.whenPressed = { onPress(options.pasteHapticMs) }
        pasteButton.setOnClickListener { onPaste() }
        suggestionRow.addView(pasteButton, LayoutParams(dp(70), dp(34)))
        addView(suggestionRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        keysPanel.orientation = VERTICAL
        addView(keysPanel, LayoutParams(LayoutParams.MATCH_PARENT, dp(style.height)))
    }

    fun bind(
        appearance: Appearance,
        options: Options,
        language: Language,
        keys: KeyRows,
        enter: EnterIcon = EnterIcon.RETURN,
        pasteAllowed: Boolean = true
    ) {
        val changedKeys = rows != keys || this.language != language
        this.options = options
        this.language = language
        words.layoutDirection = if (language == Language.FA) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        this.enter = enter
        this.style = appearance
        this.rows = keys
        setBackgroundColor(appearance.surface)
        val configuration = resources.configuration
        val height = if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            min(appearance.height, (configuration.screenHeightDp * 0.53f).roundToInt().coerceAtLeast(92))
        } else {
            min(appearance.height, (configuration.screenHeightDp * 0.66f).roundToInt().coerceAtLeast(126))
        }
        if (keysPanel.layoutParams.height != dp(height)) {
            keysPanel.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(height))
        }
        pasteButton.visibility = if (pasteAllowed) View.VISIBLE else View.INVISIBLE
        pasteButton.text = if (language == Language.FA) "چسباندن" else "Paste"
        pasteButton.contentDescription = pasteButton.text
        applyTileStyle(pasteButton, control = true, widthPercent = 100, font = 12)
        completions.forEach { tile ->
            applyTileStyle(tile, control = false, widthPercent = 100, font = 14, bare = true)
        }

        if (changedKeys) buildKeys()
        tiles.forEach { (key, tile) ->
            val font = when (key.action) {
                KeyAction.SYMBOLS, KeyAction.MORE, KeyAction.LETTERS, KeyAction.ZWNJ,
                KeyAction.NUMPAD, KeyAction.EMOJI -> min(appearance.font, 14)
                KeyAction.SPACE -> min(appearance.font, 13)
                else -> appearance.font
            }
            applyTileStyle(tile, key.action != KeyAction.TEXT && key.action != KeyAction.SPACE,
                appearance.scale, font)
        }
        updateKeyLabels()
    }

    fun showShift(active: Boolean, capsLock: Boolean) {
        if (shifted == active && locked == capsLock) return
        shifted = active
        locked = capsLock
        updateKeyLabels()
    }

    fun showSuggestions(words: List<String>) {
        completions.forEachIndexed { index, tile ->
            val word = words.getOrNull(index).orEmpty()
            tile.text = word
            tile.contentDescription = word
            tile.visibility = if (word.isEmpty()) View.INVISIBLE else View.VISIBLE
        }
    }

    private fun buildKeys() {
        tiles.clear()
        keysPanel.removeAllViews()
        val widest = rows.maxOf { row -> row.sumOf { it.weight.toDouble() }.toFloat() }
        for (row in rows) {
            val view = WeightedKeyRow(context, row.map { it.weight }, widest)
            for (key in row) {
                val tile = KeyTile(context)
                tile.whenPressed = { onPress(key.hapticMs) }
                tile.setOnClickListener { onKey(key) }
                when (key.action) {
                    KeyAction.BACKSPACE -> tile.repeatClick = { onKey(key) }
                    KeyAction.SYMBOLS, KeyAction.SPACE, KeyAction.LANGUAGE ->
                        tile.setOnLongClickListener { onLongKey(key) }
                    else -> Unit
                }
                tiles.add(key to tile)
                view.addView(tile)
            }
            keysPanel.addView(view, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun updateKeyLabels() {
        for ((key, tile) in tiles) {
            tile.icon = when (key.action) {
                KeyAction.SHIFT -> if (locked) KeyIcon.CAPS else if (shifted) KeyIcon.SHIFT_ACTIVE else KeyIcon.SHIFT
                KeyAction.BACKSPACE -> KeyIcon.DELETE
                KeyAction.LANGUAGE -> KeyIcon.GLOBE
                KeyAction.ENTER -> when (enter) {
                    EnterIcon.RETURN -> KeyIcon.RETURN
                    EnterIcon.NEXT, EnterIcon.GO -> KeyIcon.ARROW
                    EnterIcon.SEARCH -> KeyIcon.SEARCH
                    EnterIcon.DONE -> KeyIcon.CHECK
                    EnterIcon.SEND -> KeyIcon.SEND
                }
                else -> null
            }
            tile.text = if (tile.icon == null) label(key, language, shifted) else ""
            tile.contentDescription = if (key.action == KeyAction.TEXT) tile.text
            else accessibilityLabel(key.action)
            tile.invalidate()
        }
    }

    private fun accessibilityLabel(action: KeyAction): String {
        if (action == KeyAction.SHIFT && locked) return if (language == Language.FA) "شیفت قفل‌شده" else "Caps lock"
        if (action == KeyAction.ENTER) {
            return when (enter) {
                EnterIcon.DONE -> if (language == Language.FA) "انجام" else "Done"
                EnterIcon.SEARCH -> if (language == Language.FA) "جست‌وجو" else "Search"
                EnterIcon.SEND -> if (language == Language.FA) "ارسال" else "Send"
                EnterIcon.NEXT -> if (language == Language.FA) "بعدی" else "Next"
                EnterIcon.GO -> if (language == Language.FA) "رفتن" else "Go"
                EnterIcon.RETURN -> if (language == Language.FA) "خط جدید" else "Enter"
            }
        }
        if (language == Language.FA) return action.label
        return when (action) {
            KeyAction.BACKSPACE -> "Backspace"
            KeyAction.ZWNJ -> "Zero-width non-joiner"
            KeyAction.LANGUAGE -> "Switch to Persian"
            else -> action.name.lowercase().replaceFirstChar { it.uppercase() }
        }
    }

    private fun applyTileStyle(
        tile: KeyTile, control: Boolean, widthPercent: Int, font: Int, bare: Boolean = false
    ) {
        tile.setTextColor(style.ink)
        tile.adjustTextSize(font)
        tile.fillPercent = widthPercent
        tile.inset = dp(if (bare) 2 else style.gap).div(2f)
        tile.setTileBackground(keyBackground(style, control, options.highlight, bare))
        tile.invalidate()
    }

    private fun keyBackground(style: Appearance, control: Boolean, highlight: Boolean, bare: Boolean): StateListDrawable {
        val base = if (control) style.control else style.key
        val shape = if (bare) KeyFrame.FLAT else style.frame
        val darkened = ColorUtils.blendARGB(style.surface, base, 0.18f)
        val normal = when (shape) {
            KeyFrame.FILLED -> base
            KeyFrame.OUTLINED -> darkened
            KeyFrame.FLAT -> Color.TRANSPARENT
        }

        fun drawable(color: Int, stroke: Int? = null) = GradientDrawable().apply {
            cornerRadius = dp(style.radius).toFloat()
            setColor(color)
            if (stroke != null) setStroke(dp(1).coerceAtLeast(1), stroke)
        }

        return StateListDrawable().apply {
            val shaderBase = if (shape == KeyFrame.FLAT) style.surface else base
            if (highlight) {
                val brighter = ColorUtils.blendARGB(shaderBase, Color.WHITE, if (bare) 0.16f else 0.32f)
                val ring = if (ColorUtils.calculateLuminance(shaderBase) > 0.86) 0xff9f84cf.toInt() else null
                addState(intArrayOf(android.R.attr.state_pressed), drawable(brighter, ring))
            }
            addState(intArrayOf(android.R.attr.state_focused), drawable(normal, style.ink))
            addState(intArrayOf(), drawable(normal, if (shape == KeyFrame.OUTLINED) base else null))
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    companion object {
        fun label(key: KeySpec, language: Language, shifted: Boolean = false): String = when (key.action) {
            KeyAction.TEXT -> key.output(language, shifted).let { value ->
                if (value.firstOrNull()?.let { Character.getType(it) == Character.NON_SPACING_MARK.toInt() } == true)
                    "◌$value" else value
            }
            KeyAction.SHIFT -> "⇧"
            KeyAction.BACKSPACE -> "⌫"
            KeyAction.ENTER -> "↵"
            KeyAction.LANGUAGE -> if (language == Language.FA) "EN" else "فا"
            KeyAction.SPACE -> if (language == Language.FA) "فارسی" else "English"
            KeyAction.ZWNJ -> if (language == Language.FA) "نیم" else "ZWNJ"
            KeyAction.LETTERS -> if (language == Language.FA) "الفبا" else "ABC"
            KeyAction.SYMBOLS -> if (language == Language.FA) "۱۲۳؟" else "?123"
            KeyAction.MORE -> if (language == Language.FA) "٪#+" else "=\\<"
            KeyAction.NUMPAD -> if (language == Language.FA) "۱۲۳" else "123"
            KeyAction.EMOJI -> "☺"
        }
    }
}

private class WeightedKeyRow(
    context: Context,
    private val weights: List<Float>,
    private val maxWeight: Float
) : ViewGroup(context) {
    private val rowWeight = weights.sum()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val perWeight = width / maxWeight
        var position = (width - rowWeight * perWeight) / 2f
        for (index in weights.indices) {
            val left = position.roundToInt()
            position += weights[index] * perWeight
            getChildAt(index).measure(
                MeasureSpec.makeMeasureSpec(position.roundToInt() - left, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            )
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var offset = ((width - rowWeight * (width / maxWeight)) / 2f).roundToInt()
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            child.layout(offset, 0, offset + child.measuredWidth, height)
            offset += child.measuredWidth
        }
    }
}

private enum class KeyIcon { SHIFT, SHIFT_ACTIVE, CAPS, DELETE, GLOBE, RETURN, ARROW, SEARCH, CHECK, SEND }

private class KeyTile(context: Context) : TextView(context) {
    var whenPressed: (() -> Unit)? = null
    var repeatClick: (() -> Unit)? = null
        set(value) {
            field = value
            setOnLongClickListener {
                if (field == null || !isPressed) return@setOnLongClickListener false
                repeat.run()
                true
            }
        }
    var fillPercent = 100
    var inset = 0f
    var icon: KeyIcon? = null
    private var configuredFont = 0
    private val lines = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val path = Path()
    private val repeat = object : Runnable {
        override fun run() {
            if (isPressed && isAttachedToWindow) {
                repeatClick?.invoke()
                postDelayed(this, 55)
            }
        }
    }

    init {
        gravity = Gravity.CENTER
        isFocusable = true
        isSoundEffectsEnabled = false
        isHapticFeedbackEnabled = false
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        textDirection = TEXT_DIRECTION_FIRST_STRONG
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    fun adjustTextSize(font: Int) {
        if (font == configuredFont) return
        setAutoSizeTextTypeUniformWithConfiguration(9, font, 1, TypedValue.COMPLEX_UNIT_SP)
        configuredFont = font
    }

    override fun getAccessibilityClassName() = "android.widget.Button"

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && isEnabled) {
            isPressed = true
            whenPressed?.invoke()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(repeat)
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(repeat)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val selected = icon
        if (selected == null) {
            super.onDraw(canvas)
            return
        }
        val displayScale = resources.displayMetrics.density
        val size = minOf(21f * displayScale, width * 0.67f, height * 0.7f)
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(size / 24f, size / 24f)
        lines.color = currentTextColor
        when (selected) {
            KeyIcon.SHIFT, KeyIcon.SHIFT_ACTIVE, KeyIcon.CAPS -> {
                lines.style = if (selected == KeyIcon.SHIFT) Paint.Style.STROKE else Paint.Style.FILL
                polygon(canvas, 12f, 4f, 21f, 13f, 17f, 13f, 17f, 19f,
                    7f, 19f, 7f, 13f, 3f, 13f)
                lines.style = Paint.Style.STROKE
                if (selected == KeyIcon.CAPS) canvas.drawLine(7f, 22f, 17f, 22f, lines)
            }
            KeyIcon.DELETE -> {
                polygon(canvas, 9f, 5f, 22f, 5f, 22f, 19f, 9f, 19f, 2f, 12f)
                canvas.drawLine(12f, 9f, 18f, 15f, lines)
                canvas.drawLine(18f, 9f, 12f, 15f, lines)
            }
            KeyIcon.GLOBE -> {
                canvas.drawCircle(12f, 12f, 9f, lines)
                canvas.drawOval(8f, 3f, 16f, 21f, lines)
                canvas.drawLine(3f, 12f, 21f, 12f, lines)
            }
            KeyIcon.SEARCH -> {
                canvas.drawCircle(10f, 10f, 6f, lines)
                canvas.drawLine(14.5f, 14.5f, 20f, 20f, lines)
            }
            KeyIcon.CHECK -> stroke(canvas, 4f, 12f, 9f, 17f, 20f, 6f)
            KeyIcon.RETURN -> {
                stroke(canvas, 20f, 5f, 20f, 14f, 4f, 14f)
                stroke(canvas, 9f, 9f, 4f, 14f, 9f, 19f)
            }
            KeyIcon.ARROW -> stroke(canvas, 4f, 12f, 20f, 12f, 15f, 7f, 20f, 12f, 15f, 17f)
            KeyIcon.SEND -> {
                polygon(canvas, 3f, 4f, 21f, 12f, 3f, 20f, 7f, 12f)
                canvas.drawLine(7f, 12f, 20f, 12f, lines)
            }
        }
        canvas.restore()
    }

    fun setTileBackground(drawable: StateListDrawable) {
        background = TileInsetDrawable(drawable)
    }

    private inner class TileInsetDrawable(
        private val inner: android.graphics.drawable.Drawable
    ) : android.graphics.drawable.InsetDrawable(inner, 0) {
        override fun onBoundsChange(bounds: android.graphics.Rect) {
            super.onBoundsChange(bounds)
            val padX = inset + bounds.width() * (100 - fillPercent) / 200f
            val padY = inset + bounds.height() * (100 - fillPercent) / 200f
            val x = padX.roundToInt().coerceAtMost((bounds.width() - 1).coerceAtLeast(0) / 2)
            val y = padY.roundToInt().coerceAtMost((bounds.height() - 1).coerceAtLeast(0) / 2)
            inner.setBounds(bounds.left + x, bounds.top + y, bounds.right - x, bounds.bottom - y)
        }
    }

    private fun polygon(canvas: Canvas, vararg points: Float) = drawPath(canvas, true, points)

    private fun stroke(canvas: Canvas, vararg points: Float) = drawPath(canvas, false, points)

    private fun drawPath(canvas: Canvas, closed: Boolean, points: FloatArray) {
        path.reset()
        path.moveTo(points[0], points[1])
        for (index in 2 until points.size step 2) path.lineTo(points[index], points[index + 1])
        if (closed) path.close()
        canvas.drawPath(path, lines)
    }
}
