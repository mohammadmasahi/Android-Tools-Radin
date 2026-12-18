package io.disconnected.keyboard

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlin.math.roundToInt

private data class EditKey(val row: Int, val index: Int?, val spec: KeySpec)

@Composable
internal fun LayoutEditor(store: Preferences, appearance: Appearance, options: Options, haptics: KeyHaptics) {
    var language by rememberSaveable { mutableStateOf(store.language()) }
    var page by rememberSaveable { mutableStateOf(Page.LETTERS) }
    var rows by remember(language, page) { mutableStateOf(store.rows(language, page)) }
    var editing by remember(language, page) { mutableStateOf<EditKey?>(null) }
    var reset by remember(language, page) { mutableStateOf(false) }

    fun save(updated: KeyRows) {
        rows = updated.filter { it.isNotEmpty() }
        store.saveRows(language, page, rows)
    }

    Panel("زبان و صفحه") {
        LanguageChips(language) { language = it }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Page.entries.forEach { option ->
                FilterChip(selected = page == option, onClick = { page = option }, label = { Text(option.label) })
            }
        }
        SecondaryText("یک کلید را لمس کنید تا جایگاه، عرض یا مدت لرزش آن را تغییر دهید.")
    }
    Panel("پیش‌نمایش چیدمان") {
        LiveKeyboard(appearance, options, language, rows, haptics)
    }

    rows.forEachIndexed { rowIndex, row ->
        Panel("ردیف ${rowIndex + 1}") {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEachIndexed { column, key ->
                        AssistChip(
                            onClick = { editing = EditKey(rowIndex, column, key) },
                            label = { Text(KeyboardView.label(key, language), maxLines = 1) }
                        )
                    }
                }
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { editing = EditKey(rowIndex, null, KeySpec()) },
                    enabled = row.size < Layouts.MAX_KEYS
                ) { Text("افزودن کلید") }
                TextButton(
                    enabled = rowIndex > 0,
                    onClick = { save(rows.toMutableList().apply { add(rowIndex - 1, removeAt(rowIndex)) }) }
                ) { Text("انتقال به بالا") }
                TextButton(
                    enabled = rowIndex < rows.lastIndex,
                    onClick = { save(rows.toMutableList().apply { add(rowIndex + 1, removeAt(rowIndex)) }) }
                ) { Text("انتقال به پایین") }
                if (rows.size > 1 && Layouts.canRemove(language, page, rows, row)) {
                    TextButton(onClick = { save(rows.toMutableList().apply { removeAt(rowIndex) }) }) {
                        Text("حذف ردیف")
                    }
                }
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            enabled = rows.size < Layouts.MAX_ROWS,
            onClick = { editing = EditKey(rows.size, null, KeySpec()) }
        ) { Text("افزودن ردیف") }
        TextButton(onClick = { reset = true }) { Text("بازیابی این صفحه") }
    }

    editing?.let { edit ->
        val existing = edit.index != null
        EditKeyDialog(
            edit = edit,
            language = language,
            page = page,
            rows = rows,
            options = options,
            haptics = haptics,
            close = { editing = null },
            remove = if (existing && Layouts.canRemove(language, page, rows, listOf(edit.spec))) {
                {
                    save(rows.map { row -> row.filterNot { it.id == edit.spec.id } })
                    editing = null
                }
            } else null,
            apply = { changed, targetRow, index ->
                val updated = rows.map { row -> row.filterNot { it.id == edit.spec.id }.toMutableList() }
                    .toMutableList()
                if (targetRow == updated.size) updated.add(mutableListOf())
                val target = updated[targetRow]
                target.add(index.coerceIn(0, target.size), if (existing) changed else changed.copy(id = UUID.randomUUID().toString()))
                save(updated)
                editing = null
            }
        )
    }

    if (reset) {
        ConfirmReset("بازیابی چیدمان", "چیدمان و لرزش‌های جداگانهٔ کلیدهای این صفحه به حالت پیش‌فرض برمی‌گردند.",
            cancel = { reset = false }) {
            store.resetRows(language, page)
            rows = store.rows(language, page)
            reset = false
        }
    }
}

@Composable
private fun EditKeyDialog(
    edit: EditKey,
    language: Language,
    page: Page,
    rows: KeyRows,
    options: Options,
    haptics: KeyHaptics,
    close: () -> Unit,
    remove: (() -> Unit)?,
    apply: (KeySpec, Int, Int) -> Unit
) {
    var draft by remember(edit) { mutableStateOf(edit.spec) }
    var targetRow by remember(edit) { mutableStateOf(edit.row) }
    var targetIndex by remember(edit) { mutableStateOf(edit.index ?: rows.getOrNull(edit.row)?.size ?: 0) }
    var choosingAction by remember { mutableStateOf(false) }
    var choosingRow by remember { mutableStateOf(false) }
    val shifted = page == Page.LETTERS
    val editingExisting = edit.index != null

    fun availableSlots(rowIndex: Int): Int {
        val count = rows.getOrNull(rowIndex)?.size ?: 0
        return count - if (rowIndex == edit.row && editingExisting) 1 else 0
    }

    AlertDialog(
        onDismissRequest = close,
        title = {
            Text(if (editingExisting) "ویرایش کلید ${KeyboardView.label(edit.spec, language)}" else "افزودن کلید")
        },
        text = {
            Column(
                Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                if (!editingExisting) {
                    Column {
                        TextButton(onClick = { choosingAction = true }) { Text("نوع کلید · ${draft.action.label}") }
                        DropdownMenu(expanded = choosingAction, onDismissRequest = { choosingAction = false }) {
                            KeyAction.entries.filter { it != KeyAction.SHIFT || shifted }.forEach { action ->
                                DropdownMenuItem(text = { Text(action.label) }, onClick = {
                                    draft = draft.copy(action = action)
                                    choosingAction = false
                                })
                            }
                        }
                    }
                }
                if (draft.action == KeyAction.TEXT) {
                    OutlinedTextField(
                        draft.value,
                        { draft = draft.copy(value = cleanKeyText(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("متن کلید") }
                    )
                    if (shifted) {
                        OutlinedTextField(
                            draft.shiftedValue,
                            { draft = draft.copy(shiftedValue = cleanKeyText(it)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("متن با شیفت (اختیاری)") }
                        )
                    }
                }

                IntegerSlider("عرض نسبی", (draft.weight * 100).roundToInt(), 60..600, "٪", {
                    draft = draft.copy(weight = it / 100f)
                })
                if (editingExisting) {
                    Column {
                        TextButton(onClick = { choosingRow = true }) { Text("ردیف مقصد · ${targetRow + 1}") }
                        DropdownMenu(expanded = choosingRow, onDismissRequest = { choosingRow = false }) {
                            rows.indices.filter { availableSlots(it) < Layouts.MAX_KEYS }.forEach { row ->
                                DropdownMenuItem(text = { Text("ردیف ${row + 1}") }, onClick = {
                                    targetRow = row
                                    targetIndex = targetIndex.coerceAtMost(availableSlots(row))
                                    choosingRow = false
                                })
                            }
                        }
                    }
                }
                if (availableSlots(targetRow) > 0) {
                    IntegerSlider("جایگاه از چپ", targetIndex + 1, 1..(availableSlots(targetRow) + 1), "",
                        { targetIndex = it - 1 })
                }
                DurationOverride("مدت لرزش اختصاصی", draft.hapticMs, options) {
                    draft = draft.copy(hapticMs = it)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { haptics.tick(options, draft.hapticMs) },
                        enabled = options.haptics && (draft.hapticMs ?: options.hapticMs) > 0
                    ) { Text("آزمایش لرزش") }
                    if (remove != null) {
                        TextButton(onClick = remove) { Text("حذف کلید", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { apply(draft, targetRow, targetIndex) },
                enabled = draft.action != KeyAction.TEXT || draft.value.isNotBlank()
            ) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onClick = close) { Text("لغو") } }
    )
}

private fun cleanKeyText(value: String): String {
    val clean = value.filterNot { it.isISOControl() }
    val limit = Layouts.MAX_TEXT_LENGTH
    val length = if (clean.length > limit && clean[limit - 1].isHighSurrogate()) limit - 1 else limit
    return clean.take(length)
}
