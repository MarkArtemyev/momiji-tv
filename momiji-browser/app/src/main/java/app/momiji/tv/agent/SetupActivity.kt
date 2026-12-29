package app.momiji.tv.agent

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import app.momiji.tv.R

class SetupActivity : Activity() {

    private lateinit var prefs: AgentPrefs
    private lateinit var service: TextView
    private lateinit var key: TextView
    private lateinit var button: TextView
    private lateinit var model: TextView
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        prefs = AgentPrefs(this)
        service = findViewById(R.id.status_service)
        key = findViewById(R.id.status_key)
        button = findViewById(R.id.status_button)
        model = findViewById(R.id.model_info)

        findViewById<View>(R.id.btn_service).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }
        findViewById<View>(R.id.btn_button).setOnClickListener {
            prefs.learning = true
            refresh()
        }
        findViewById<View>(R.id.btn_voice).setOnClickListener { AgentService.instance?.listen() ?: refresh() }
        findViewById<TextView>(R.id.btn_test).setOnClickListener {
            val command = if (sendImages()) R.string.agent_test_image else R.string.agent_test_text
            AgentService.instance?.command(getString(command)) ?: refresh()
        }
        findViewById<View>(R.id.btn_agent_settings).setOnClickListener { editSettings() }
        pop(findViewById(android.R.id.content))
        findViewById<View>(R.id.btn_service).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        prefs.watch(listener)
        refresh()
    }

    override fun onPause() {
        prefs.unwatch(listener)
        if (prefs.learning && AgentService.instance == null) prefs.learning = false
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (prefs.learning && event.keyCode !in AgentService.RESERVED) {
            if (event.action == KeyEvent.ACTION_UP) {
                prefs.trigger = event.keyCode
                prefs.learning = false
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun sendImages() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && prefs.screenshots

    private fun refresh() {
        val running = AgentService.instance != null
        service.text = getString(if (running) R.string.agent_service_on else R.string.agent_service_off)
        val cloud = prefs.key.isNotBlank()
        key.setText(when {
            !cloud -> R.string.agent_local_status
            sendImages() -> R.string.agent_cloud_status_image
            else -> R.string.agent_cloud_status_text
        })
        findViewById<TextView>(R.id.btn_test).visibility = if (cloud) View.VISIBLE else View.GONE
        button.text = when {
            prefs.learning -> getString(R.string.agent_button_learning)
            prefs.trigger != 0 -> getString(R.string.agent_button_set, AgentService.keyName(prefs.trigger))
            else -> getString(R.string.agent_button_missing)
        }
        val spares = prefs.chain.drop(1).joinToString(", ").ifEmpty { "нет" }
        model.text = getString(R.string.agent_voice_info) + if (cloud)
            "\n" + getString(R.string.agent_model_info, prefs.model, spares, prefs.thinking) else ""
    }

    private fun editSettings() {
        if (prefs.learning) prefs.learning = false
        val editor = layoutInflater.inflate(R.layout.dialog_agent_settings, null)
        val keyInput = editor.findViewById<EditText>(R.id.agent_edit_key).apply {
            if (prefs.key.isNotBlank()) setHint(R.string.agent_edit_existing_key)
        }
        val modelInput = editor.findViewById<EditText>(R.id.agent_edit_model).apply { setText(prefs.model) }
        val fallbackInput = editor.findViewById<EditText>(R.id.agent_edit_fallback).apply { setText(prefs.fallback) }
        val screenshots = editor.findViewById<CheckBox>(R.id.agent_screenshots).apply {
            isChecked = sendImages()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                isEnabled = false
                setText(R.string.agent_images_unsupported)
            }
        }
        val levels = (listOf("off", "minimal", "low", "medium", "high") + prefs.thinking).distinct()
        val thinkingInput = editor.findViewById<Spinner>(R.id.agent_edit_thinking).apply {
            adapter = ArrayAdapter(this@SetupActivity, android.R.layout.simple_spinner_item, levels).apply {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(levels.indexOf(prefs.thinking))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.agent_btn_settings)
            .setView(editor)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.agent_save_settings) { _, _ ->
                val replacement = keyInput.text.toString().trim()
                if ((replacement.isNotEmpty() && replacement != prefs.key) || screenshots.isChecked != prefs.screenshots) {
                    AgentService.instance?.clearConversation()
                }
                prefs.saveSettings(
                    replacement,
                    modelInput.text.toString(),
                    fallbackInput.text.toString(),
                    levels[thinkingInput.selectedItemPosition],
                    screenshots.isChecked,
                )
                keyInput.text.clear()
            }
            .create()
        editor.findViewById<View>(R.id.agent_remove_key).apply {
            visibility = if (prefs.key.isBlank()) View.GONE else View.VISIBLE
            setOnClickListener {
                val confirmation = AlertDialog.Builder(this@SetupActivity)
                    .setTitle(R.string.agent_remove_title)
                    .setMessage(R.string.agent_remove_explanation)
                    .setPositiveButton(R.string.agent_remove_confirm) { _, _ ->
                        AgentService.instance?.clearConversation()
                        prefs.removeKey()
                        keyInput.text.clear()
                        dialog.dismiss()
                        this@SetupActivity.findViewById<View>(R.id.btn_agent_settings).requestFocus()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .create()
                confirmation.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                confirmation.show()
                confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
            }
        }
        dialog.setOnDismissListener { keyInput.text.clear() }
        dialog.window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        dialog.show()
    }

    private fun pop(v: View) {
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) pop(v.getChildAt(i))
        } else if (v.isFocusable) {
            v.setOnFocusChangeListener { view, has ->
                val s = if (has) 1.08f else 1f
                view.animate().scaleX(s).scaleY(s).setDuration(120).start()
            }
        }
    }
}
