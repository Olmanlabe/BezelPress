package com.bezelpress.app

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

class IslandSettingsFragment : Fragment(R.layout.fragment_island_settings) {

    private lateinit var switchIslandEnabled: MaterialSwitch
    private lateinit var notifDot: View
    private lateinit var notifTitle: TextView
    private lateinit var notifDesc: TextView
    private lateinit var btnOpenNotifAccess: MaterialButton

    private lateinit var switchIslandPreview: MaterialSwitch
    private lateinit var sliderIslandY: Slider
    private lateinit var sliderIslandX: Slider
    private lateinit var sliderIslandWidth: Slider
    private lateinit var sliderIslandHeight: Slider
    private lateinit var sliderIdleHoleSize: Slider

    private lateinit var valIslandY: TextView
    private lateinit var valIslandX: TextView
    private lateinit var valIslandWidth: TextView
    private lateinit var valIslandHeight: TextView
    private lateinit var valIdleHoleSize: TextView

    private lateinit var chipGroupIdleAction: com.google.android.material.chip.ChipGroup
    private lateinit var toggleFeel: MaterialButtonToggleGroup
    private lateinit var switchIslandMedia: MaterialSwitch
    private lateinit var switchIslandAlerts: MaterialSwitch
    private lateinit var switchIslandCharge: MaterialSwitch

    private var config: IslandConfig = IslandConfig()
    private var isUpdatingUi = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val content = view.findViewById<ViewGroup>(R.id.islandContent)
        view.findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            parentFragmentManager.popBackStack()
        }

        switchIslandEnabled = view.findViewById(R.id.switchIslandEnabled)
        notifDot = view.findViewById(R.id.notifDot)
        notifTitle = view.findViewById(R.id.notifTitle)
        notifDesc = view.findViewById(R.id.notifDesc)
        btnOpenNotifAccess = view.findViewById(R.id.btnOpenNotifAccess)

        switchIslandPreview = view.findViewById(R.id.switchIslandPreview)
        val btnTestMusic = view.findViewById<MaterialButton>(R.id.btnTestMusic)
        val btnTestNotif = view.findViewById<MaterialButton>(R.id.btnTestNotif)
        val btnTestCharge = view.findViewById<MaterialButton>(R.id.btnTestCharge)
        val btnTestExpand = view.findViewById<MaterialButton>(R.id.btnTestExpand)

        sliderIslandY = view.findViewById(R.id.sliderIslandY)
        sliderIslandX = view.findViewById(R.id.sliderIslandX)
        sliderIslandWidth = view.findViewById(R.id.sliderIslandWidth)
        sliderIslandHeight = view.findViewById(R.id.sliderIslandHeight)
        sliderIdleHoleSize = view.findViewById(R.id.sliderIdleHoleSize)

        valIslandY = view.findViewById(R.id.valIslandY)
        valIslandX = view.findViewById(R.id.valIslandX)
        valIslandWidth = view.findViewById(R.id.valIslandWidth)
        valIslandHeight = view.findViewById(R.id.valIslandHeight)
        valIdleHoleSize = view.findViewById(R.id.valIdleHoleSize)

        chipGroupIdleAction = view.findViewById(R.id.chipGroupIdleAction)
        toggleFeel = view.findViewById(R.id.toggleFeel)
        switchIslandMedia = view.findViewById(R.id.switchIslandMedia)
        switchIslandAlerts = view.findViewById(R.id.switchIslandAlerts)
        switchIslandCharge = view.findViewById(R.id.switchIslandCharge)
        val btnResetIsland = view.findViewById<MaterialButton>(R.id.btnResetIsland)

        config = BezelPrefs.loadIsland(requireContext())
        applyConfigToUi(config)

        btnOpenNotifAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        view.findViewById<MaterialButton>(R.id.btnOpenSystemNotif).setOnClickListener {
            try {
                startActivity(Intent("android.settings.NOTIFICATION_SETTINGS"))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        switchIslandEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(enabled = isChecked))
        }

        switchIslandPreview.setOnCheckedChangeListener { _, isChecked ->
            (activity as? MainActivity)?.setIslandPreview(isChecked)
        }

        btnTestMusic.setOnClickListener {
            if (!config.enabled) {
                switchIslandEnabled.isChecked = true
            }
            (activity as? MainActivity)?.triggerIslandDemoMusic()
        }

        btnTestNotif.setOnClickListener {
            if (!config.enabled) {
                switchIslandEnabled.isChecked = true
            }
            (activity as? MainActivity)?.triggerIslandDemoNotif()
        }

        btnTestCharge.setOnClickListener {
            if (!config.enabled) {
                switchIslandEnabled.isChecked = true
            }
            (activity as? MainActivity)?.triggerIslandDemoCharge()
        }

        btnTestExpand.setOnClickListener {
            if (!config.enabled) {
                switchIslandEnabled.isChecked = true
            }
            val act = activity as? MainActivity
            act?.triggerIslandDemoMusic()
            view.postDelayed({ act?.expandIslandNow() }, 120L)
        }

        sliderIslandY.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(topMarginDp = value))
        }

        sliderIslandX.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(offsetXDp = value))
        }

        sliderIslandWidth.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(pillWidthDp = value))
        }

        sliderIslandHeight.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(pillHeightDp = value))
        }

        sliderIdleHoleSize.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            saveAndApply(config.copy(idleHoleSizeDp = value))
        }

        chipGroupIdleAction.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val action = when (checkedIds.first()) {
                R.id.chipActionFlashlight -> BezelPrefs.IDLE_ACTION_FLASHLIGHT
                R.id.chipActionOpenApp -> BezelPrefs.IDLE_ACTION_OPEN_APP
                R.id.chipActionScreenshot -> BezelPrefs.IDLE_ACTION_SCREENSHOT
                R.id.chipActionLock -> BezelPrefs.IDLE_ACTION_LOCK_SCREEN
                R.id.chipActionNotifs -> BezelPrefs.IDLE_ACTION_NOTIFICATIONS
                else -> BezelPrefs.IDLE_ACTION_NONE
            }
            saveAndApply(config.copy(idleTapAction = action))
        }

        toggleFeel.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val feel = when (checkedId) {
                R.id.btnFeelSilky -> 0
                R.id.btnFeelSnappy -> 2
                else -> 1
            }
            saveAndApply(config.copy(motionFeel = feel))
        }

        switchIslandMedia.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(showMedia = isChecked))
        }

        switchIslandAlerts.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(showNotifications = isChecked))
        }

        switchIslandCharge.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            saveAndApply(config.copy(showCharging = isChecked))
        }

        btnResetIsland.setOnClickListener {
            val defaults = BezelPrefs.resetIsland(requireContext())
            config = defaults
            applyConfigToUi(defaults)
            populateLiveModuleSwitches(view.findViewById(R.id.liveModulesContainer))
            (activity as? MainActivity)?.onIslandConfigChanged(defaults)
        }

        populateLiveModuleSwitches(view.findViewById(R.id.liveModulesContainer))
        MainActivity.animateStaggeredEntrance(content)
    }

    private fun populateLiveModuleSwitches(container: android.widget.LinearLayout) {
        container.removeAllViews()
        val ctx = requireContext()
        val density = resources.displayMetrics.density

        data class ModuleItem(
            val title: String,
            val subtitle: String,
            val getter: (IslandConfig) -> Boolean,
            val setter: (IslandConfig, Boolean) -> IslandConfig
        )

        val items = listOf(
            ModuleItem("Eşitlenmiş Şarkı Sözleri", "Çalan şarkının anlık 1 satırlık sözünü göster", { it.showLyrics }, { c, v -> c.copy(showLyrics = v) }),
            ModuleItem("Albüm Kapağı Harelenmesi", "Kapak renkleriyle arka planda canlı ışık efekti", { it.albumGlow }, { c, v -> c.copy(albumGlow = v) }),
            ModuleItem("El Feneri", "Fener açıldığında göster ve adadan tek tıkla kapat", { it.showFlashlight }, { c, v -> c.copy(showFlashlight = v) }),
            ModuleItem("Rahatsız Etme", "Sessiz / Rahatsız Etme modu aktifken göster", { it.showDnd }, { c, v -> c.copy(showDnd = v) }),
            ModuleItem("Saat", "Kronometre, zamanlayıcı ve aktif alarmlar", { it.showClock }, { c, v -> c.copy(showClock = v) }),
            ModuleItem("Haritalar", "Google Haritalar / navigasyon canlı yönlendirme", { it.showMaps }, { c, v -> c.copy(showMaps = v) }),
            ModuleItem("Ses Kaydedici", "Canlı kayıt dalga formu ve süre göstergesi", { it.showVoiceRecorder }, { c, v -> c.copy(showVoiceRecorder = v) }),
            ModuleItem("Mevcut Mod", "Aktif Modlar ve Rutinler durumu", { it.showCurrentMode }, { c, v -> c.copy(showCurrentMode = v) }),
            ModuleItem("Samsung Health", "Canlı egzersiz ve yürüyüş takibi", { it.showHealth }, { c, v -> c.copy(showHealth = v) }),
            ModuleItem("Google Spor", "Canlı maç skorları", { it.showSports }, { c, v -> c.copy(showSports = v) }),
            ModuleItem("Google Finans", "Canlı borsa ve kur takibi", { it.showFinance }, { c, v -> c.copy(showFinance = v) }),
            ModuleItem("Samsung Notes", "Not içi canlı kayıt ve eşitleme", { it.showNotes }, { c, v -> c.copy(showNotes = v) }),
            ModuleItem("Interpreter", "Canlı çeviri oturumu", { it.showInterpreter }, { c, v -> c.copy(showInterpreter = v) }),
            ModuleItem("Bixby", "Bixby canlı etkileşimleri", { it.showBixby }, { c, v -> c.copy(showBixby = v) }),
            ModuleItem("Acil Durum Paylaşımı", "SOS ve konum paylaşımı durumu", { it.showEmergency }, { c, v -> c.copy(showEmergency = v) }),
            ModuleItem("Ses Yayını", "Auracast ve ses yayını kontrolleri", { it.showAudioBroadcast }, { c, v -> c.copy(showAudioBroadcast = v) })
        )

        items.forEachIndexed { idx, item ->
            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, (10 * density).toInt(), 0, (10 * density).toInt())
            }

            val textCol = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                setPadding(0, 0, (12 * density).toInt(), 0)
            }

            val tvTitle = TextView(ctx).apply {
                text = item.title
                textSize = 14f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            }
            val tvSub = TextView(ctx).apply {
                text = item.subtitle
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            }
            textCol.addView(tvTitle)
            textCol.addView(tvSub)

            val sw = MaterialSwitch(ctx).apply {
                isChecked = item.getter(config)
                setOnCheckedChangeListener { _, checked ->
                    if (!isUpdatingUi) {
                        saveAndApply(item.setter(config, checked))
                    }
                }
            }

            row.addView(textCol)
            row.addView(sw)
            container.addView(row)

            if (idx < items.lastIndex) {
                val divider = View(ctx).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        (1 * density).toInt()
                    )
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.stroke_subtle))
                    alpha = 0.55f
                }
                container.addView(divider)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateNotifPermissionUi()
    }

    override fun onPause() {
        super.onPause()
        (activity as? MainActivity)?.setIslandPreview(false)
    }

    private fun updateNotifPermissionUi() {
        val ctx = requireContext()
        val granted = IslandNotificationListener.isEnabled(ctx)
        val dotDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                ContextCompat.getColor(
                    ctx,
                    if (granted) R.color.status_active else R.color.status_inactive
                )
            )
        }
        notifDot.background = dotDrawable

        if (granted) {
            notifTitle.setText(R.string.notif_perm_granted)
            notifDesc.setText(R.string.notif_perm_granted_desc)
            btnOpenNotifAccess.visibility = View.GONE
        } else {
            notifTitle.setText(R.string.notif_perm_needed)
            notifDesc.setText(R.string.notif_perm_needed_desc)
            btnOpenNotifAccess.visibility = View.VISIBLE
        }
    }

    private fun applyConfigToUi(c: IslandConfig) {
        isUpdatingUi = true
        switchIslandEnabled.isChecked = c.enabled
        sliderIslandY.value = c.topMarginDp
        sliderIslandX.value = c.offsetXDp
        sliderIslandWidth.value = c.pillWidthDp
        sliderIslandHeight.value = c.pillHeightDp
        sliderIdleHoleSize.value = c.idleHoleSizeDp

        val actionChipId = when (c.idleTapAction) {
            BezelPrefs.IDLE_ACTION_FLASHLIGHT -> R.id.chipActionFlashlight
            BezelPrefs.IDLE_ACTION_OPEN_APP -> R.id.chipActionOpenApp
            BezelPrefs.IDLE_ACTION_SCREENSHOT -> R.id.chipActionScreenshot
            BezelPrefs.IDLE_ACTION_LOCK_SCREEN -> R.id.chipActionLock
            BezelPrefs.IDLE_ACTION_NOTIFICATIONS -> R.id.chipActionNotifs
            else -> R.id.chipActionNone
        }
        chipGroupIdleAction.check(actionChipId)

        val feelBtn = when (c.motionFeel) {
            0 -> R.id.btnFeelSilky
            2 -> R.id.btnFeelSnappy
            else -> R.id.btnFeelBalanced
        }
        toggleFeel.check(feelBtn)

        switchIslandMedia.isChecked = c.showMedia
        switchIslandAlerts.isChecked = c.showNotifications
        switchIslandCharge.isChecked = c.showCharging
        updateLabels(c)
        isUpdatingUi = false
    }

    private fun updateLabels(c: IslandConfig) {
        valIslandY.text = "${c.topMarginDp.roundToInt()} dp"
        val xInt = c.offsetXDp.roundToInt()
        valIslandX.text = if (xInt > 0) "+$xInt dp" else "$xInt dp"
        valIslandWidth.text = "${c.pillWidthDp.roundToInt()} dp"
        valIslandHeight.text = "${c.pillHeightDp.roundToInt()} dp"
        valIdleHoleSize.text = "${c.idleHoleSizeDp.roundToInt()} dp"
    }

    private fun saveAndApply(updated: IslandConfig) {
        config = updated
        BezelPrefs.saveIsland(requireContext(), updated)
        updateLabels(updated)
        (activity as? MainActivity)?.onIslandConfigChanged(updated)
    }
}
