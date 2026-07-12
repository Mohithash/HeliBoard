// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.clipboard.manager

import android.app.AlertDialog
import android.content.ClipboardManager
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import android.view.WindowManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.RichInputConnection
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs

class TextExpansionCoordinator(private val ime: LatinIME, private val connection: RichInputConnection) {
    private val repository by lazy { ClipboardRepositoryProvider.open(ime) }

    /** Returns true when the just-typed delimiter matched a snippet. */
    fun afterCharacter(): Boolean {
        val values = Settings.getValues() ?: return false
        val packageName = values.mInputAttributes.mTargetApplicationPackageName
        val blocked = ime.prefs().getString(PREF_BLOCKED_APPS, "").orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).toSet()
        if (!ExpansionPrivacyGate.allowed(ExpansionGateContext(
                enabled = ime.prefs().getBoolean(PREF_ENABLED, true),
                password = values.mInputAttributes.mIsPasswordField,
                incognito = values.mIncognitoModeEnabled,
                noLearning = values.mInputAttributes.mNoLearning,
                packageName = packageName,
                blockedPackages = blocked,
            ))) return false
        val before = connection.getTextBeforeCursor(256, 0)?.toString() ?: return false
        val settings = settings()
        val candidate = TextExpansionMatcher.find(before, settings) { shortcut, caseSensitive ->
            repository.findByShortcut(shortcut, caseSensitive)
        } ?: return false
        val selectionStart = connection.expectedSelectionStart
        val selectionEnd = connection.expectedSelectionEnd
        if (candidate.item.templateMode == TemplateSelectionMode.ASK && candidate.item.templates.size > 1) {
            showTemplatePicker(candidate, before, selectionStart, selectionEnd)
        } else {
            apply(candidate, TemplateResolver.chooseTemplate(candidate.item), before, selectionStart, selectionEnd)
        }
        return true
    }

    fun insert(itemId: String): Boolean {
        val item = repository.get(itemId)?.takeIf { it.kind == ClipboardItemKind.SNIPPET } ?: return false
        val template = TemplateResolver.chooseTemplate(item)
        if (item.formFields.isNotEmpty() || template.contains("\${clipboard}")) {
            showForm(item, template, null)
            return true
        }
        val resolved = runCatching { resolver().resolve(template) }.getOrNull() ?: return false
        commitInsertion(item, resolved)
        return true
    }

    private fun commitInsertion(item: ClipboardItem, resolved: ResolvedTemplate) {
        connection.beginBatchEdit()
        connection.commitText(resolved.text, 1)
        val end = connection.expectedSelectionEnd
        if (resolved.cursor != resolved.text.length) connection.setSelection(end - resolved.text.length + resolved.cursor, end - resolved.text.length + resolved.cursor)
        connection.endBatchEdit()
        markUsed(item)
    }

    private fun showTemplatePicker(candidate: ExpansionCandidate, before: String, start: Int, end: Int) {
        val labels = candidate.item.templates.map { it.replace('\n', ' ').take(80) }.toTypedArray()
        val dialog = AlertDialog.Builder(ime).setTitle(R.string.clipboard_choose_expansion)
            .setItems(labels) { _, index -> apply(candidate, candidate.item.templates[index], before, start, end) }
            .setNegativeButton(R.string.ai_cancel, null).create()
        val params = dialog.window?.attributes
        params?.token = ime.window.window?.decorView?.windowToken
        params?.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
        dialog.window?.attributes = params
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        dialog.show()
    }

    private fun apply(candidate: ExpansionCandidate, template: String, before: String, start: Int, end: Int) {
        val current = connection.getTextBeforeCursor(before.length, 0)?.toString()
        if (current != before || connection.expectedSelectionStart != start || connection.expectedSelectionEnd != end) return
        if (candidate.item.formFields.isNotEmpty() || template.contains("\${clipboard}")) {
            showForm(candidate.item, template, PendingReplacement(candidate, before, start, end))
            return
        }
        val resolved = runCatching { resolver().resolve(template) }.getOrNull() ?: return
        commitReplacement(candidate, resolved, before, start, end)
    }

    private fun commitReplacement(candidate: ExpansionCandidate, resolved: ResolvedTemplate, before: String, start: Int, end: Int) {
        val current = connection.getTextBeforeCursor(before.length, 0)?.toString()
        if (current != before || connection.expectedSelectionStart != start || connection.expectedSelectionEnd != end) return
        val replacement = resolved.text + candidate.trailingDelimiter
        connection.beginBatchEdit()
        connection.deleteTextBeforeCursor(candidate.deleteLength)
        connection.commitText(replacement, 1)
        val newEnd = connection.expectedSelectionEnd
        if (resolved.cursor != resolved.text.length) {
            val target = newEnd - replacement.length + resolved.cursor
            connection.setSelection(target, target)
        }
        connection.endBatchEdit()
        markUsed(candidate.item)
    }

    private data class PendingReplacement(
        val candidate: ExpansionCandidate, val before: String, val start: Int, val end: Int,
    )

    /** Answers live only in this dialog. Dismissal leaves both the editor and repository untouched. */
    private fun showForm(item: ClipboardItem, template: String, pending: PendingReplacement?) {
        val container = LinearLayout(ime).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
        }
        val inputs = linkedMapOf<String, View>()
        item.formFields.forEach { field ->
            container.addView(TextView(ime).apply { text = field.label + if (field.required) " *" else "" })
            val view: View = when (field.type) {
                SnippetFieldType.CHECKBOX -> CheckBox(ime).apply {
                    isChecked = field.defaultValue?.toBooleanStrictOrNull() ?: false
                    contentDescription = field.label
                }
                SnippetFieldType.CHOICE -> Spinner(ime).apply {
                    adapter = ArrayAdapter(ime, android.R.layout.simple_spinner_dropdown_item, field.choices)
                    val selected = field.defaultValue?.let(field.choices::indexOf) ?: -1
                    if (selected >= 0) setSelection(selected)
                    contentDescription = field.label
                }
                else -> EditText(ime).apply {
                    setText(field.defaultValue.orEmpty())
                    hint = field.label
                    contentDescription = field.label
                    inputType = when (field.type) {
                        SnippetFieldType.MULTILINE -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        SnippetFieldType.NUMBER -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                        SnippetFieldType.DATE -> InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
                        else -> InputType.TYPE_CLASS_TEXT
                    }
                    if (field.type == SnippetFieldType.MULTILINE) minLines = 3
                }
            }
            inputs[field.id] = view
            container.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val useClipboard = if (template.contains("\${clipboard}")) CheckBox(ime).apply {
            text = ime.getString(R.string.clipboard_form_use_clipboard_once)
            contentDescription = text
            container.addView(this)
        } else null
        if (template.contains("\${contact}")) {
            container.addView(TextView(ime).apply { text = ime.getString(R.string.clipboard_contact_deferred) })
        }
        val dialog = attachedDialog(AlertDialog.Builder(ime)
            .setTitle(R.string.clipboard_form_title)
            .setView(container)
            .setNegativeButton(R.string.ai_cancel, null)
            .setPositiveButton(R.string.clipboard_form_preview, null)
            .create())
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val answers = inputs.mapValues { (_, view) -> when (view) {
                    is CheckBox -> view.isChecked.toString()
                    is Spinner -> view.selectedItem?.toString().orEmpty()
                    is EditText -> view.text.toString()
                    else -> ""
                } }
                val validation = SnippetFormValidator.fill(item.formFields, answers)
                item.formFields.forEach { field -> (inputs[field.id] as? EditText)?.error = validation.errors[field.id] }
                if (!validation.valid) return@setOnClickListener
                if (template.contains("\${contact}")) return@setOnClickListener
                val clipboardText = if (useClipboard?.isChecked == true) {
                    (ime.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .primaryClip?.getItemAt(0)?.coerceToText(ime)?.toString()
                } else null
                if (template.contains("\${clipboard}") && clipboardText == null) {
                    useClipboard?.error = ime.getString(R.string.clipboard_form_clipboard_required)
                    return@setOnClickListener
                }
                val resolved = runCatching { resolver().resolve(template, TemplateResolutionContext(
                    fields = validation.values, explicitClipboardText = clipboardText,
                )) }.getOrElse {
                    (container.getChildAt(container.childCount - 1) as? TextView)?.error = it.message
                    return@setOnClickListener
                }
                dialog.dismiss()
                showPreview(item, resolved, pending)
            }
        }
        dialog.show()
    }

    private fun showPreview(item: ClipboardItem, resolved: ResolvedTemplate, pending: PendingReplacement?) {
        val preview = resolved.text.take(20_000)
        val dialog = attachedDialog(AlertDialog.Builder(ime)
            .setTitle(R.string.clipboard_form_preview_title)
            .setMessage(preview)
            .setNegativeButton(R.string.ai_cancel, null)
            .setPositiveButton(R.string.clipboard_form_insert) { _, _ ->
                if (pending == null) commitInsertion(item, resolved)
                else commitReplacement(pending.candidate, resolved, pending.before, pending.start, pending.end)
            }.create())
        dialog.show()
    }

    private fun attachedDialog(dialog: AlertDialog): AlertDialog {
        val params = dialog.window?.attributes
        params?.token = ime.window.window?.decorView?.windowToken
        params?.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
        dialog.window?.attributes = params
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        return dialog
    }

    private fun resolver() = TemplateResolver(snippetLookup = { shortcut -> repository.findByShortcut(shortcut, false) })

    private fun markUsed(item: ClipboardItem) {
        val now = System.currentTimeMillis()
        repository.upsert(item.copy(lastUsedAt = now, updatedAt = now, useCount = item.useCount + 1), false)
    }

    private fun settings(): ExpansionSettings {
        val prefs = ime.prefs()
        val delimiters = prefs.getStringSet(PREF_DELIMITERS, null)?.mapNotNull {
            runCatching { ExpansionDelimiter.valueOf(it) }.getOrNull()
        }?.toSet() ?: setOf(ExpansionDelimiter.SPACE, ExpansionDelimiter.TAB, ExpansionDelimiter.ENTER)
        return ExpansionSettings(true, delimiters, prefs.getString(PREF_EXPLICIT_TRIGGER, "::").orEmpty().take(8))
    }

    companion object {
        const val PREF_ENABLED = "clipboard_expander_enabled"
        const val PREF_DELIMITERS = "clipboard_expander_delimiters"
        const val PREF_EXPLICIT_TRIGGER = "clipboard_expander_explicit_trigger"
        const val PREF_BLOCKED_APPS = "clipboard_expander_blocked_packages"
    }
}
