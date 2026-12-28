package com.bezelpress.app

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusDesc: TextView
    private lateinit var restrictedTipContainer: LinearLayout
    private lateinit var btnOpenAccessibility: MaterialButton
    private lateinit var btnAppInfo: MaterialButton

    private lateinit var switchPreview: MaterialSwitch
    private lateinit var btnTestUp: MaterialButton
    private lateinit var btnTestDown: MaterialButton

    private lateinit var toggleEdge: MaterialButtonToggleGroup
    private lateinit var toggleMode: MaterialButtonToggleGroup

    private lateinit var labelUpYPos: TextView
    private lateinit var downYContainer: LinearLayout

    private lateinit var sliderUpYPos: Slider
    private lateinit var sliderDownYPos: Slider
    private lateinit var sliderLength: Slider
    private lateinit var sliderDepth: Slider
    private lateinit var sliderSpread: Slider

    private lateinit var valUpYPos: TextView
    private lateinit var valDownYPos: TextView
    private lateinit var valLength: TextView
    private lateinit var valDepth: TextView
    private lateinit var valSpread: TextView

    private lateinit var switchHaptic: MaterialSwitch
    private lateinit var btnReset: MaterialButton

    // Fallback in-app preview overlay when the AccessibilityService isn't enabled yet
    private lateinit var localPreviewOverlay: BezelOverlayView

    private var config: BezelConfig = BezelConfig()
    private var isUpdatingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupLocalPreviewOverlay()
        config = BezelPrefs.load(this)
        applyConfigToUi(config)
        setupListeners()
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatusUi()
        syncPreviewState(switchPreview.isChecked)
    }

    override fun onPause() {
        super.onPause()
        // Never leave calibration preview stuck on screen when leaving the app
        BezelAccessibilityService.instance?.setPreviewMode(false)
        localPreviewOverlay.setPreviewMode(false)
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        statusDot = findViewById(R.id.statusDot)
        statusTitle = findViewById(R.id.statusTitle)
        statusDesc = findViewById(R.id.statusDesc)
        restrictedTipContainer = findViewById(R.id.restrictedTipContainer)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnAppInfo = findViewById(R.id.btnAppInfo)

        switchPreview = findViewById(R.id.switchPreview)
        btnTestUp = findViewById(R.id.btnTestUp)
        btnTestDown = findViewById(R.id.btnTestDown)

        toggleEdge = findViewById(R.id.toggleEdge)
        toggleMode = findViewById(R.id.toggleMode)

        labelUpYPos = findViewById(R.id.labelUpYPos)
        downYContainer = findViewById(R.id.downYContainer)

        sliderUpYPos = findViewById(R.id.sliderUpYPos)
        sliderDownYPos = findViewById(R.id.sliderDownYPos)
        sliderLength = findViewById(R.id.sliderLength)
        sliderDepth = findViewById(R.id.sliderDepth)
        sliderSpread = findViewById(R.id.sliderSpread)

        valUpYPos = findViewById(R.id.valUpYPos)
        valDownYPos = findViewById(R.id.valDownYPos)
        valLength = findViewById(R.id.valLength)
        valDepth = findViewById(R.id.valDepth)
        valSpread = findViewById(R.id.valSpread)

        switchHaptic = findViewById(R.id.switchHaptic)
        btnReset = findViewById(R.id.btnReset)
    }

    private fun setupLocalPreviewOverlay() {
        val stripWidthPx = (48f * resources.displayMetrics.density).toInt()
        localPreviewOverlay = BezelOverlayView(this).apply {
            isClickable = false
            isFocusable = false
        }
        val params = FrameLayout.LayoutParams(
            stripWidthPx,
            FrameLayout.LayoutParams.MATCH_PARENT,
            if (config.isRightEdge) Gravity.END else Gravity.START
        )
        rootContainer.addView(localPreviewOverlay, params)
    }

    private fun updateLocalOverlayGravity() {
        val params = localPreviewOverlay.layoutParams as FrameLayout.LayoutParams
        params.gravity = if (config.isRightEdge) Gravity.END else Gravity.START
        localPreviewOverlay.layoutParams = params
    }

    private fun updateServiceStatusUi() {
        val active = BezelAccessibilityService.isRunning()
        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (active) R.color.status_active else R.color.status_inactive
                )
            )
        }
        statusDot.background = dotDrawable

        if (active) {
            statusTitle.setText(R.string.status_active)
            statusDesc.setText(R.string.status_active_desc)
            restrictedTipContainer.visibility = View.GONE
            localPreviewOverlay.visibility = View.GONE
            localPreviewOverlay.setPreviewMode(false)
        } else {
            statusTitle.setText(R.string.status_inactive)
            statusDesc.setText(R.string.status_inactive_desc)
            restrictedTipContainer.visibility = View.VISIBLE
            localPreviewOverlay.visibility = View.VISIBLE
        }
    }

    private fun updateModeVisibility(isSplit: Boolean) {
        if (isSplit) {
            labelUpYPos.setText(R.string.label_up_y_pos)
            downYContainer.visibility = View.VISIBLE
        } else {
            labelUpYPos.setText(R.string.label_y_pos)
            downYContainer.visibility = View.GONE
        }
    }

    private fun applyConfigToUi(c: BezelConfig) {
        isUpdatingUi = true
        toggleEdge.check(if (c.isRightEdge) R.id.btnEdgeRight else R.id.btnEdgeLeft)
        toggleMode.check(if (c.isSplitButtons) R.id.btnModeSplit else R.id.btnModeSingle)

        sliderUpYPos.value = c.upYPercent
        sliderDownYPos.value = c.downYPercent
        sliderLength.value = c.buttonLengthDp
        sliderDepth.value = c.depthDp
        sliderSpread.value = c.spreadDp

        switchHaptic.isChecked = c.hapticEnabled
        updateModeVisibility(c.isSplitButtons)

        updateValueLabels(c)
        localPreviewOverlay.updateConfig(c)
        updateLocalOverlayGravity()
        isUpdatingUi = false
    }

    private fun updateValueLabels(c: BezelConfig) {
        valUpYPos.text = String.format("%.1f%%", c.upYPercent)
        valDownYPos.text = String.format("%.1f%%", c.downYPercent)
        valLength.text = "${c.buttonLengthDp.roundToInt()} dp"
        valDepth.text = "${c.depthDp.roundToInt()} dp"
        valSpread.text = "${c.spreadDp.roundToInt()} dp"
    }

    private fun saveAndApply(updated: BezelConfig) {
        config = updated
        BezelPrefs.save(this, updated)
        updateValueLabels(updated)
        updateModeVisibility(updated.isSplitButtons)
        localPreviewOverlay.updateConfig(updated)
        updateLocalOverlayGravity()
    }

    private fun syncPreviewState(enabled: Boolean) {
        val service = BezelAccessibilityService.instance
        if (service != null) {
            localPreviewOverlay.setPreviewMode(false)
            service.setPreviewMode(enabled)
        } else {
            localPreviewOverlay.setPreviewMode(enabled)
        }
    }

    private fun setupListeners() {
        btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnAppInfo.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        }

        switchPreview.setOnCheckedChangeListener { _, isChecked ->
            syncPreviewState(isChecked)
        }

        btnTestUp.setOnClickListener {
            if (switchPreview.isChecked) {
                switchPreview.isChecked = false
            }
            val service = BezelAccessibilityService.instance
            if (service != null) {
                service.pulseUp()
            } else {
                localPreviewOverlay.pulseUp()
            }
        }

        btnTestDown.setOnClickListener {
            if (switchPreview.isChecked) {
                switchPreview.isChecked = false
            }
            val service = BezelAccessibilityService.instance
            if (service != null) {
                service.pulseDown()
            } else {
                localPreviewOverlay.pulseDown()
            }
        }

        toggleEdge.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            saveAndApply(config.copy(isRightEdge = checkedId == R.id.btnEdgeRight))
        }

        toggleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            saveAndApply(config.copy(isSplitButtons = checkedId == R.id.btnModeSplit))
        }

        sliderUpYPos.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(upYPercent = value))
        }

        sliderDownYPos.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(downYPercent = value))
        }

        sliderLength.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(buttonLengthDp = value))
        }

        sliderDepth.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(depthDp = value))
        }

        sliderSpread.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(spreadDp = value))
        }

        switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(hapticEnabled = isChecked))
        }

        btnReset.setOnClickListener {
            val defaults = BezelPrefs.reset(this)
            config = defaults
            applyConfigToUi(defaults)
        }
    }
}
