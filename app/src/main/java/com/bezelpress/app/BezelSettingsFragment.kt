package com.bezelpress.app

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

class BezelSettingsFragment : Fragment(R.layout.fragment_bezel_settings) {

    private lateinit var switchBezelEnabled: MaterialSwitch
    private lateinit var switchPreview: MaterialSwitch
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

    private lateinit var switchBezelLandscape: MaterialSwitch
    private lateinit var switchHaptic: MaterialSwitch

    private var config: BezelConfig = BezelConfig()
    private var isUpdatingUi = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val content = view.findViewById<ViewGroup>(R.id.bezelContent)
        view.findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        switchBezelEnabled = view.findViewById(R.id.switchBezelEnabled)
        switchPreview = view.findViewById(R.id.switchPreview)
        val btnTestUp = view.findViewById<MaterialButton>(R.id.btnTestUp)
        val btnTestDown = view.findViewById<MaterialButton>(R.id.btnTestDown)

        toggleEdge = view.findViewById(R.id.toggleEdge)
        toggleMode = view.findViewById(R.id.toggleMode)

        labelUpYPos = view.findViewById(R.id.labelUpYPos)
        downYContainer = view.findViewById(R.id.downYContainer)

        sliderUpYPos = view.findViewById(R.id.sliderUpYPos)
        sliderDownYPos = view.findViewById(R.id.sliderDownYPos)
        sliderLength = view.findViewById(R.id.sliderLength)
        sliderDepth = view.findViewById(R.id.sliderDepth)
        sliderSpread = view.findViewById(R.id.sliderSpread)

        valUpYPos = view.findViewById(R.id.valUpYPos)
        valDownYPos = view.findViewById(R.id.valDownYPos)
        valLength = view.findViewById(R.id.valLength)
        valDepth = view.findViewById(R.id.valDepth)
        valSpread = view.findViewById(R.id.valSpread)

        switchBezelLandscape = view.findViewById(R.id.switchBezelLandscape)
        switchHaptic = view.findViewById(R.id.switchHaptic)
        val btnReset = view.findViewById<MaterialButton>(R.id.btnReset)

        config = BezelPrefs.load(requireContext())
        applyConfigToUi(config)

        switchBezelEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(enabled = isChecked))
        }

        switchPreview.setOnCheckedChangeListener { _, isChecked ->
            (activity as? MainActivity)?.setBezelPreview(isChecked)
        }

        btnTestUp.setOnClickListener {
            if (switchPreview.isChecked) switchPreview.isChecked = false
            (activity as? MainActivity)?.pulseBezelUp()
        }

        btnTestDown.setOnClickListener {
            if (switchPreview.isChecked) switchPreview.isChecked = false
            (activity as? MainActivity)?.pulseBezelDown()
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

        switchBezelLandscape.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(landscapeEnabled = isChecked))
        }

        switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(hapticEnabled = isChecked))
        }

        btnReset.setOnClickListener {
            val defaults = BezelPrefs.reset(requireContext())
            config = defaults
            applyConfigToUi(defaults)
            (activity as? MainActivity)?.onBezelConfigChanged(defaults)
        }

        MainActivity.animateStaggeredEntrance(content)
    }

    override fun onPause() {
        super.onPause()
        (activity as? MainActivity)?.setBezelPreview(false)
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
        switchBezelEnabled.isChecked = c.enabled
        toggleEdge.check(if (c.isRightEdge) R.id.btnEdgeRight else R.id.btnEdgeLeft)
        toggleMode.check(if (c.isSplitButtons) R.id.btnModeSplit else R.id.btnModeSingle)

        sliderUpYPos.value = c.upYPercent
        sliderDownYPos.value = c.downYPercent
        sliderLength.value = c.buttonLengthDp
        sliderDepth.value = c.depthDp
        sliderSpread.value = c.spreadDp

        switchBezelLandscape.isChecked = c.landscapeEnabled
        switchHaptic.isChecked = c.hapticEnabled
        updateModeVisibility(c.isSplitButtons)
        updateLabels(c)
        isUpdatingUi = false
    }

    private fun updateLabels(c: BezelConfig) {
        valUpYPos.text = String.format("%.1f%%", c.upYPercent)
        valDownYPos.text = String.format("%.1f%%", c.downYPercent)
        valLength.text = "${c.buttonLengthDp.roundToInt()} dp"
        valDepth.text = "${c.depthDp.roundToInt()} dp"
        valSpread.text = "${c.spreadDp.roundToInt()} dp"
    }

    private fun saveAndApply(updated: BezelConfig) {
        config = updated
        BezelPrefs.save(requireContext(), updated)
        updateLabels(updated)
        updateModeVisibility(updated.isSplitButtons)
        (activity as? MainActivity)?.onBezelConfigChanged(updated)
    }
}
