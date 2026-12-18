package io.disconnected.keyboard

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale
import kotlin.math.roundToInt

internal val ScreenColor = Color(0xff151418)
internal val PanelColor = Color(0xff211f25)
private val Lavender = Color(0xffccbee9)
private val Palette = darkColorScheme(
    primary = Lavender,
    onPrimary = Color(0xff292135),
    primaryContainer = Color(0xff3d334a),
    onPrimaryContainer = Color(0xffe6d9fc),
    background = ScreenColor,
    surface = PanelColor,
    onSurface = Color(0xfff3eff6),
    onSurfaceVariant = Color(0xffc7c0cc),
    outline = Color(0xff81788a),
    outlineVariant = Color(0xff423c49)
)

class SettingsActivity : ComponentActivity() {
    private lateinit var preferences: Preferences
    private lateinit var haptics: KeyHaptics
    private var enabled by mutableStateOf(false)
    private var selected by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        preferences = Preferences(this)
        haptics = KeyHaptics(this)
        setContent {
            MaterialTheme(colorScheme = Palette) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    SettingsHome(
                        preferences, haptics, enabled, selected,
                        openAndroidSettings = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                        chooseKeyboard = { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshStatus()
    }

    private fun refreshStatus() {
        val own = ComponentName(this, DisconnectedIme::class.java)
        enabled = getSystemService(InputMethodManager::class.java).enabledInputMethodList
            .any { ComponentName.unflattenFromString(it.id) == own }
        val active = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        selected = active?.let(ComponentName::unflattenFromString) == own
    }
}

private enum class SettingsTab(val title: String) {
    SETUP("راه‌اندازی"),
    STYLE("ظاهر"),
    FEEDBACK("بازخورد"),
    LAYOUT("چیدمان")
}

@Composable
private fun SettingsHome(
    store: Preferences,
    haptics: KeyHaptics,
    enabled: Boolean,
    selected: Boolean,
    openAndroidSettings: () -> Unit,
    chooseKeyboard: () -> Unit
) {
    var tab by rememberSaveable { mutableStateOf(SettingsTab.SETUP) }
    var appearance by remember { mutableStateOf(store.appearance()) }
    var options by remember { mutableStateOf(store.options()) }
    var previewLanguage by rememberSaveable { mutableStateOf(store.language()) }
    var trialText by remember { mutableStateOf("") }

    Surface(color = ScreenColor, modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(painterResource(R.drawable.ic_keyboard), contentDescription = null, Modifier.size(44.dp))
                    Column {
                        Text("Disconnected Keyboard", style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        SecondaryText("صفحه‌کلید آفلاین فارسی و انگلیسی")
                    }
                }
                SettingsTabs(tab) { tab = it }
                key(tab) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        when (tab) {
                            SettingsTab.SETUP -> {
                                Setup(
                                    enabled, selected, openAndroidSettings, chooseKeyboard,
                                    trialText, { trialText = it }
                                )
                                PreviewPanel(store, appearance, options, haptics, previewLanguage) { previewLanguage = it }
                            }
                            SettingsTab.STYLE -> {
                                PreviewPanel(store, appearance, options, haptics, previewLanguage) { previewLanguage = it }
                                AppearancePanel(appearance) { new ->
                                    appearance = new
                                    store.save(new)
                                }
                                Panel("پیشنهادها و صفحات اضافی") {
                                    SettingSwitch("پیشنهاد واژه", "تکمیل واژه با دیکشنری محلی", options.suggestions) {
                                        options = options.copy(suggestions = it)
                                        store.save(options)
                                    }
                                    HorizontalDivider()
                                    SettingSwitch("صفحه عددی", "نگه داشتن کلید اعداد یا ورود به یک فیلد عددی", options.numpad) {
                                        options = options.copy(numpad = it)
                                        store.save(options)
                                    }
                                    HorizontalDivider()
                                    SettingSwitch("صفحه ایموجی", "با نگه داشتن کلید فاصله", options.emoji) {
                                        options = options.copy(emoji = it)
                                        store.save(options)
                                    }
                                }
                            }
                            SettingsTab.FEEDBACK -> {
                                FeedbackPanel(options, haptics) {
                                    options = it
                                    store.save(it)
                                }
                                PreviewPanel(store, appearance, options, haptics, previewLanguage) { previewLanguage = it }
                            }
                            SettingsTab.LAYOUT -> LayoutEditor(store, appearance, options, haptics)
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTabs(current: SettingsTab, choose: (SettingsTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(15.dp))
            .background(PanelColor).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (tab in SettingsTab.entries) {
            val active = tab == current
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                    .background(if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .selectable(active, role = Role.Tab) { choose(tab) }.padding(vertical = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(tab.title, style = MaterialTheme.typography.labelLarge,
                    color = if (active) Palette.onPrimaryContainer else Palette.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Setup(
    enabled: Boolean,
    selected: Boolean,
    openAndroidSettings: () -> Unit,
    chooseKeyboard: () -> Unit,
    value: String,
    change: (String) -> Unit
) {
    Panel("راه‌اندازی اندروید") {
        if (selected) {
            Text("Disconnected Keyboard فعال و انتخاب شده است.", color = Lavender,
                style = MaterialTheme.typography.bodyMedium)
        } else {
            SecondaryText(if (enabled) "صفحه‌کلید فعال است. آن را به‌عنوان روش ورود متن انتخاب کنید."
                else "در تنظیمات اندروید، Disconnected Keyboard را فعال کنید.")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!enabled) Button(onClick = openAndroidSettings) { Text("فعال‌کردن صفحه‌کلید") }
            if (enabled && !selected) Button(onClick = chooseKeyboard) { Text("انتخاب صفحه‌کلید") }
            if (selected) OutlinedButton(onClick = chooseKeyboard) { Text("مدیریت روش ورود متن") }
        }
    }
    Panel("آزمایش تایپ") {
        OutlinedTextField(
            value,
            { change(it.take(1_000)) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("اینجا فارسی و انگلیسی تایپ کنید") },
            minLines = 2,
            maxLines = 4,
            trailingIcon = if (value.isEmpty()) null else {
                { TextButton(onClick = { change("") }) { Text("پاک") } }
            }
        )
    }
}

@Composable
internal fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(19.dp), color = PanelColor, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
internal fun SecondaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun LanguageChips(language: Language, choose: (Language) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Language.entries.forEach { option ->
            FilterChip(selected = option == language, onClick = { choose(option) }, label = { Text(option.label) })
        }
    }
}

@Composable
private fun PreviewPanel(
    store: Preferences,
    appearance: Appearance,
    options: Options,
    haptics: KeyHaptics,
    language: Language,
    choose: (Language) -> Unit
) {
    Panel("پیش‌نمایش") {
        LanguageChips(language, choose)
        LiveKeyboard(appearance, options, language, store.rows(language, Page.LETTERS), haptics)
    }
}

@Composable
internal fun LiveKeyboard(
    appearance: Appearance,
    options: Options,
    language: Language,
    keys: KeyRows,
    haptics: KeyHaptics
) {
    var currentOptions by remember { mutableStateOf(options) }
    var shifted by remember(language, keys) { mutableStateOf(false) }
    AndroidView(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
        factory = { context ->
            KeyboardView(
                context,
                onKey = { if (it.action == KeyAction.SHIFT) shifted = !shifted },
                onPress = { haptics.tick(currentOptions, it) }
            )
        },
        update = {
            currentOptions = options
            it.bind(appearance, options, language, keys)
            it.showShift(shifted, false)
            it.showSuggestions(emptyList())
        }
    )
}

@Composable
private fun AppearancePanel(appearance: Appearance, change: (Appearance) -> Unit) {
    var colorSlot by remember { mutableStateOf<ColorSlot?>(null) }
    var reset by remember { mutableStateOf(false) }
    Panel("ظاهر صفحه‌کلید") {
        for (slot in ColorSlot.entries) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { colorSlot = slot }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(slot.title)
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(Color(slot.read(appearance)))
                        .border(1.dp, Palette.outline, CircleShape)
                )
            }
        }
        HorizontalDivider()
        Text("کادر کلیدها", style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            KeyFrame.entries.forEach { frame ->
                FilterChip(
                    selected = frame == appearance.frame,
                    onClick = { change(appearance.copy(frame = frame)) },
                    label = { Text(frame.label) }
                )
            }
        }
        IntegerSlider("ارتفاع بخش کلیدها", appearance.height, 168..334, "dp",
            { change(appearance.copy(height = it)) })
        IntegerSlider("اندازهٔ کلیدها", appearance.scale, 72..100, "٪",
            { change(appearance.copy(scale = it)) })
        IntegerSlider("فاصلهٔ کلیدها", appearance.gap, 0..10, "dp",
            { change(appearance.copy(gap = it)) })
        IntegerSlider("گردی گوشه‌ها", appearance.radius, 0..24, "dp",
            { change(appearance.copy(radius = it)) })
        IntegerSlider("اندازهٔ متن کلیدها", appearance.font, 13..30, "sp",
            { change(appearance.copy(font = it)) })
        TextButton(onClick = { reset = true }) { Text("بازیابی ظاهر پیش‌فرض") }
    }

    colorSlot?.let { slot ->
        ColorDialog(slot.title, slot.read(appearance), close = { colorSlot = null }) { color ->
            change(slot.write(appearance, color))
            colorSlot = null
        }
    }
    if (reset) {
        ConfirmReset("بازیابی ظاهر پیش‌فرض", "رنگ‌ها و اندازه‌ها به حالت اولیه برمی‌گردند.",
            cancel = { reset = false }) {
            change(Appearance())
            reset = false
        }
    }
}

private enum class ColorSlot(val title: String) {
    SURFACE("پس‌زمینه"),
    KEY("کلیدهای عادی"),
    INK("نوشتهٔ کلیدها"),
    CONTROL("کلیدهای کنترلی");

    fun read(appearance: Appearance): Int = when (this) {
        SURFACE -> appearance.surface
        KEY -> appearance.key
        INK -> appearance.ink
        CONTROL -> appearance.control
    }

    fun write(appearance: Appearance, color: Int): Appearance = when (this) {
        SURFACE -> appearance.copy(surface = color)
        KEY -> appearance.copy(key = color)
        INK -> appearance.copy(ink = color)
        CONTROL -> appearance.copy(control = color)
    }
}

@Composable
private fun ColorDialog(title: String, initial: Int, close: () -> Unit, save: (Int) -> Unit) {
    fun hex(color: Int) = String.format(Locale.ROOT, "%06X", color and 0xffffff)
    var code by remember(initial) { mutableStateOf(hex(initial)) }
    val color = code.takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xff000000.toInt())
    val swatches = listOf(0xff19181c, 0xff333137, 0xff4b4357, 0xff68617a, 0xff375266, 0xfff4f1f7)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    swatches.forEach { swatch ->
                        val int = swatch.toInt()
                        Surface(
                            onClick = { code = hex(int) },
                            modifier = Modifier.size(33.dp).border(1.dp, Palette.outline, CircleShape).semantics {
                                contentDescription = "#${hex(int)}"
                                selected = int == color
                            },
                            color = Color(int),
                            shape = CircleShape
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (int == color) Text("✓", color = if (int == 0xfff4f1f7.toInt()) ScreenColor else Color.White)
                            }
                        }
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OutlinedTextField(
                        code, { code = it.filter { char -> char in "0123456789abcdefABCDEF" }.take(6) },
                        singleLine = true,
                        label = { Text("RRGGBB") },
                        prefix = { Text("#") },
                        trailingIcon = { Box(Modifier.size(24.dp).clip(CircleShape).background(Color(color ?: initial))) }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { color?.let(save) }, enabled = color != null) { Text("ذخیره") } },
        dismissButton = { TextButton(onClick = close) { Text("لغو") } }
    )
}

@Composable
private fun FeedbackPanel(options: Options, haptics: KeyHaptics, change: (Options) -> Unit) {
    Panel("بازخورد لمس") {
        SettingSwitch("روشن‌شدن کلید", "هنگام فشردن، رنگ همان کلید روشن می‌شود.", options.highlight) {
            change(options.copy(highlight = it))
        }
        HorizontalDivider()
        SettingSwitch("لرزش کلیدها", "لرزش لمسی دستگاه هم باید فعال باشد.", options.haptics) {
            change(options.copy(haptics = it))
        }
        DurationControl("مدت پیش‌فرض لرزش", options.hapticMs) {
            change(options.copy(hapticMs = it))
        }
        TextButton(onClick = { haptics.tick(options) }, enabled = options.haptics && options.hapticMs > 0) {
            Text("آزمایش لرزش")
        }
        HorizontalDivider()
        DurationOverride("مدت لرزش دکمهٔ چسباندن", options.pasteHapticMs, options) {
            change(options.copy(pasteHapticMs = it))
        }
        listOf("اول", "دوم", "سوم").forEachIndexed { index, position ->
            DurationOverride("مدت لرزش پیشنهاد $position", options.suggestionHaptics[index], options) { duration ->
                val updated = options.suggestionHaptics.toMutableList()
                updated[index] = duration
                change(options.copy(suggestionHaptics = updated))
            }
        }
        SecondaryText("مدت لرزش هر کلید را در بخش چیدمان می‌توانید جداگانه تنظیم کنید.")
    }
}

@Composable
internal fun DurationOverride(label: String, value: Int?, options: Options, change: (Int?) -> Unit) {
    SettingSwitch(label, if (value == null) "از مدت پیش‌فرض استفاده می‌کند." else null, value != null) {
        change(if (it) options.hapticMs else null)
    }
    if (value != null) {
        DurationControl("مدت لرزش", value) { change(it) }
    }
}

@Composable
internal fun DurationControl(label: String, value: Int, change: (Int) -> Unit) {
    var input by remember(value) { mutableStateOf(value.toString()) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            OutlinedTextField(
                input,
                {
                    if (it.length <= 3 && it.all(Char::isDigit)) {
                        input = it
                        it.toIntOrNull()?.takeIf { duration -> duration in 0..Options.MAX_HAPTIC_MS }?.let(change)
                    }
                },
                modifier = Modifier.widthIn(max = 98.dp),
                singleLine = true,
                isError = input.isNotEmpty() && input.toIntOrNull()?.let { it in 0..Options.MAX_HAPTIC_MS } != true,
                suffix = { Text("ms") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        }
    }
    Slider(
        value = value.toFloat(),
        onValueChange = { change(it.roundToInt()) },
        valueRange = 0f..Options.MAX_HAPTIC_MS.toFloat()
    )
}

@Composable
internal fun SettingSwitch(label: String, detail: String?, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = change),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) SecondaryText(detail)
        }
        Switch(checked = value, onCheckedChange = null)
    }
}

@Composable
internal fun IntegerSlider(
    label: String, number: Int, range: IntRange, unit: String, update: (Int) -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(listOf(number.toString(), unit).filter { it.isNotEmpty() }.joinToString(" "), color = Lavender, style = MaterialTheme.typography.labelLarge)
    }
    Slider(
        value = number.toFloat(),
        onValueChange = { update(it.roundToInt()) },
        valueRange = range.first.toFloat()..range.last.toFloat()
    )
}

@Composable
internal fun ConfirmReset(title: String, message: String, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = confirm) { Text("بازیابی") } },
        dismissButton = { TextButton(onClick = cancel) { Text("لغو") } }
    )
}
