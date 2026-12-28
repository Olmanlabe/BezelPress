package com.bezelpress.app

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch

class HomeFragment : Fragment(R.layout.fragment_home) {

    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusDesc: TextView
    private lateinit var serviceActionsContainer: LinearLayout

    private lateinit var switchHomeBezel: MaterialSwitch
    private lateinit var switchHomeIsland: MaterialSwitch
    private lateinit var toggleTheme: MaterialButtonToggleGroup

    private var isUpdatingUi = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val homeContent = view.findViewById<ViewGroup>(R.id.homeContent)
        statusDot = view.findViewById(R.id.statusDot)
        statusTitle = view.findViewById(R.id.statusTitle)
        statusDesc = view.findViewById(R.id.statusDesc)
        serviceActionsContainer = view.findViewById(R.id.serviceActionsContainer)

        val btnOpenAccessibility = view.findViewById<MaterialButton>(R.id.btnOpenAccessibility)
        val btnAppInfo = view.findViewById<MaterialButton>(R.id.btnAppInfo)
        val cardBezel = view.findViewById<MaterialCardView>(R.id.cardBezel)
        val cardIsland = view.findViewById<MaterialCardView>(R.id.cardIsland)
        switchHomeBezel = view.findViewById(R.id.switchHomeBezel)
        switchHomeIsland = view.findViewById(R.id.switchHomeIsland)
        toggleTheme = view.findViewById(R.id.toggleTheme)

        btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnAppInfo.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", requireContext().packageName, null)
            }
            startActivity(intent)
        }

        attachSpringPressFeedback(cardBezel)
        attachSpringPressFeedback(cardIsland)

        cardBezel.setOnClickListener {
            (activity as? MainActivity)?.navigateTo(BezelSettingsFragment())
        }

        cardIsland.setOnClickListener {
            (activity as? MainActivity)?.navigateTo(IslandSettingsFragment())
        }

        switchHomeBezel.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            val updated = BezelPrefs.load(requireContext()).copy(enabled = isChecked)
            BezelPrefs.save(requireContext(), updated)
            (activity as? MainActivity)?.onBezelConfigChanged(updated)
        }

        switchHomeIsland.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            val updated = BezelPrefs.loadIsland(requireContext()).copy(enabled = isChecked)
            BezelPrefs.saveIsland(requireContext(), updated)
            (activity as? MainActivity)?.onIslandConfigChanged(updated)
        }

        toggleTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btnThemeLight -> BezelPrefs.THEME_LIGHT
                R.id.btnThemeSystem -> BezelPrefs.THEME_SYSTEM
                else -> BezelPrefs.THEME_AMOLED
            }
            (activity as? MainActivity)?.setThemeMode(mode)
        }

        MainActivity.animateStaggeredEntrance(homeContent)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val ctx = requireContext()
        val active = BezelAccessibilityService.isRunning()

        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                ContextCompat.getColor(
                    ctx,
                    if (active) R.color.status_active else R.color.status_inactive
                )
            )
        }
        statusDot.background = dotDrawable

        if (active) {
            statusTitle.setText(R.string.status_active)
            statusDesc.setText(R.string.status_active_desc)
            serviceActionsContainer.visibility = View.GONE
        } else {
            statusTitle.setText(R.string.status_inactive)
            statusDesc.setText(R.string.status_inactive_desc)
            serviceActionsContainer.visibility = View.VISIBLE
        }

        isUpdatingUi = true
        switchHomeBezel.isChecked = BezelPrefs.load(ctx).enabled
        switchHomeIsland.isChecked = BezelPrefs.loadIsland(ctx).enabled

        val themeBtnId = when (BezelPrefs.loadThemeMode(ctx)) {
            BezelPrefs.THEME_LIGHT -> R.id.btnThemeLight
            BezelPrefs.THEME_SYSTEM -> R.id.btnThemeSystem
            else -> R.id.btnThemeAmoled
        }
        toggleTheme.check(themeBtnId)
        isUpdatingUi = false
    }

    private fun attachSpringPressFeedback(target: View) {
        target.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(110L).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
                }
            }
            false
        }
    }
}
