package io.nekohasekai.sagernet.ui

import android.app.AlertDialog
import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.databinding.LayoutDialogChainWizardBinding
import io.nekohasekai.sagernet.fmt.internal.ChainBean
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.snackbar

/**
 * NekoBox Next: one-tap chain proxy wizard.
 *
 * Flow: optional entry hop -> optional middle hop -> required exit node, picked from the
 * user's real saved profiles. Presets pre-fill the chain from labels / measured latency.
 * "Create" writes a real [ChainBean] profile through [ProfileManager], optionally selects it
 * and reloads a running service. UDP-based protocols (Hysteria / TUIC / WireGuard) are flagged
 * with a compatibility reminder because nested hops are limited by the core's UDP/MTU handling.
 */
class ChainWizardDialog : DialogFragment() {

    companion object {
        const val TAG = "chain_wizard"

        private const val PRESET_HOME = 0
        private const val PRESET_DUAL = 1
        private const val PRESET_TRIPLE = 2

        private const val STATE_ENTRY = "entry"
        private const val STATE_MID = "mid"
        private const val STATE_EXIT = "exit"
    }

    private lateinit var binding: LayoutDialogChainWizardBinding

    private var profiles: List<ProxyEntity> = emptyList()
    private var loaded = false
    private var entryId: Long? = null
    private var midId: Long? = null
    private var exitId: Long? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        binding = LayoutDialogChainWizardBinding.inflate(layoutInflater)
        restoreState(savedInstanceState)

        binding.rowEntry.setOnClickListener {
            pickProfile(R.string.chain_wizard_step_entry, allowNone = true, selected = entryId) {
                entryId = it
                render()
            }
        }
        binding.rowMid.setOnClickListener {
            pickProfile(R.string.chain_wizard_step_mid, allowNone = true, selected = midId) {
                midId = it
                render()
            }
        }
        binding.rowExit.setOnClickListener {
            pickProfile(R.string.chain_wizard_step_exit, allowNone = false, selected = exitId) {
                exitId = it
                render()
            }
        }
        binding.presetHome.setOnClickListener { applyPreset(PRESET_HOME) }
        binding.presetDual.setOnClickListener { applyPreset(PRESET_DUAL) }
        binding.presetTriple.setOnClickListener { applyPreset(PRESET_TRIPLE) }

        render()

        return MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.chain_wizard_title)
            .setView(binding.root)
            .setPositiveButton(R.string.chain_wizard_create, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        (dialog as? AlertDialog)?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            createChain()
        }
        loadProfiles()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(STATE_ENTRY, entryId ?: -1L)
        outState.putLong(STATE_MID, midId ?: -1L)
        outState.putLong(STATE_EXIT, exitId ?: -1L)
    }

    private fun restoreState(state: Bundle?) {
        if (state == null) return
        entryId = state.getLong(STATE_ENTRY, -1L).takeIf { it > 0L }
        midId = state.getLong(STATE_MID, -1L).takeIf { it > 0L }
        exitId = state.getLong(STATE_EXIT, -1L).takeIf { it > 0L }
    }

    private fun loadProfiles() {
        if (loaded) return
        loaded = true
        runOnDefaultDispatcher {
            val all = try {
                SagerDatabase.proxyDao.getAll()
                    .filter { it.type != ProxyEntity.TYPE_CHAIN }
                    .sortedWith(compareBy({ it.groupId }, { it.userOrder }, { it.id }))
            } catch (e: Exception) {
                emptyList()
            }
            onMainDispatcher {
                profiles = all
                if (!isAdded || view == null) return@onMainDispatcher
                val ids = all.map { it.id }.toSet()
                entryId = entryId?.takeIf { it in ids }
                midId = midId?.takeIf { it in ids }
                exitId = exitId?.takeIf { it in ids }
                render()
            }
        }
    }

    private fun profileById(id: Long?): ProxyEntity? {
        if (id == null) return null
        return profiles.firstOrNull { it.id == id }
    }

    private fun render() {
        if (!::binding.isInitialized) return
        val context = context ?: return

        val entry = profileById(entryId)
        val mid = profileById(midId)
        val exit = profileById(exitId)

        binding.entryValue.text = labelOf(entry) ?: context.getString(R.string.chain_wizard_none)
        binding.midValue.text = labelOf(mid) ?: context.getString(R.string.chain_wizard_none)
        binding.exitValue.text = labelOf(exit) ?: if (loaded && profiles.isEmpty()) {
            context.getString(R.string.chain_wizard_no_profiles)
        } else {
            context.getString(R.string.chain_wizard_pick_exit)
        }
        binding.exitValue.setTextColor(
            context.getColorAttr(
                if (exit != null) android.R.attr.textColorPrimary else android.R.attr.textColorSecondary
            )
        )

        val selected = listOfNotNull(entry, mid, exit)
        val udpNames = selected.filter { isUdpProtocol(it) }
            .map { it.displayType() }
            .distinct()
        if (udpNames.isNotEmpty()) {
            binding.udpWarning.visibility = View.VISIBLE
            binding.udpWarningText.text = context.getString(
                R.string.chain_wizard_udp_warning, udpNames.joinToString(" / ")
            )
        } else {
            binding.udpWarning.visibility = View.GONE
        }
    }

    private fun labelOf(profile: ProxyEntity?): String? {
        if (profile == null) return null
        return try {
            "${profile.displayName()} · ${profile.displayType()}"
        } catch (e: Exception) {
            profile.displayType()
        }
    }

    private fun pickProfile(
        @StringRes titleRes: Int,
        allowNone: Boolean,
        selected: Long?,
        onPick: (Long?) -> Unit,
    ) {
        if (profiles.isEmpty()) {
            showError(if (loaded) R.string.chain_wizard_no_profiles else R.string.chain_wizard_loading)
            return
        }
        val items = ArrayList<String>()
        val ids = ArrayList<Long?>()
        if (allowNone) {
            items.add(getString(R.string.chain_wizard_none))
            ids.add(null)
        }
        for (profile in profiles) {
            val name = try {
                profile.displayName()
            } catch (e: Exception) {
                profile.id.toString()
            }
            val address = try {
                profile.displayAddress()
            } catch (e: Exception) {
                ""
            }
            val line = if (address.isBlank()) {
                "$name  ·  ${profile.displayType()}"
            } else {
                "$name  ·  ${profile.displayType()}  ·  $address"
            }
            items.add(line)
            ids.add(profile.id)
        }
        val checked = ids.indexOf(selected)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(titleRes)
            .setSingleChoiceItems(items.toTypedArray(), checked) { dialog, which ->
                onPick(ids[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyPreset(preset: Int) {
        if (profiles.isEmpty()) {
            showError(if (loaded) R.string.chain_wizard_no_profiles else R.string.chain_wizard_loading)
            return
        }
        val sorted = profiles.sortedWith(
            compareBy({ pingScore(it) }, { it.userOrder }, { it.id })
        )
        when (preset) {
            PRESET_HOME -> {
                val exit = profiles.firstOrNull { isHomeBroadband(it) } ?: profiles.lastOrNull()
                val mid = sorted.firstOrNull { it.id != exit?.id }
                entryId = null
                midId = mid?.id
                exitId = exit?.id
            }

            PRESET_DUAL -> {
                entryId = sorted.getOrNull(0)?.id
                midId = null
                exitId = sorted.getOrNull(1)?.id
            }

            PRESET_TRIPLE -> {
                // Prefer TCP-friendly nodes for the outer hops of a 3-hop chain.
                val tcp = sorted.filter { !isUdpProtocol(it) }
                val pick = (tcp + sorted).distinctBy { it.id }
                entryId = pick.getOrNull(0)?.id
                midId = pick.getOrNull(1)?.id
                exitId = pick.getOrNull(2)?.id
            }
        }
        binding.wizardError.visibility = View.GONE
        render()
        Toast.makeText(requireContext(), R.string.chain_wizard_preset_applied, Toast.LENGTH_SHORT)
            .show()
    }

    private fun pingScore(profile: ProxyEntity): Int {
        return if (profile.status == 1 && profile.ping > 0) profile.ping else 114514
    }

    private fun isUdpProtocol(profile: ProxyEntity): Boolean {
        return profile.type == ProxyEntity.TYPE_HYSTERIA ||
                profile.type == ProxyEntity.TYPE_TUIC ||
                profile.type == ProxyEntity.TYPE_WG
    }

    private fun isHomeBroadband(profile: ProxyEntity): Boolean {
        val name = try {
            profile.displayName().lowercase()
        } catch (e: Exception) {
            return false
        }
        return HOME_KEYWORDS.any { name.contains(it) }
    }

    private fun createChain() {
        if (!loaded) {
            showError(R.string.chain_wizard_loading)
            return
        }
        val exit = profileById(exitId)
        if (exit == null) {
            showError(
                if (profiles.isEmpty()) R.string.chain_wizard_no_profiles
                else R.string.chain_wizard_error_exit
            )
            return
        }
        val entry = profileById(entryId)
        val mid = profileById(midId)
        val ids = listOfNotNull(entry?.id, mid?.id, exit.id)
        if (ids.size != ids.distinct().size) {
            showError(R.string.chain_wizard_error_duplicate)
            return
        }
        val setSelected = binding.setSelected.isChecked
        val activity = activity as? MainActivity

        binding.wizardError.visibility = View.GONE
        binding.apply {
            rowEntry.isEnabled = false
            rowMid.isEnabled = false
            rowExit.isEnabled = false
        }

        val chainName = try {
            getString(R.string.chain_wizard_default_name, exit.displayName().take(24))
        } catch (e: Exception) {
            getString(R.string.chain_wizard_title)
        }

        runOnDefaultDispatcher {
            var error: String? = null
            try {
                val bean = ChainBean().apply {
                    this.name = chainName
                    this.proxies = ArrayList(ids)
                }
                bean.applyDefaultValues()
                val entity = ProfileManager.createProfile(DataStore.currentGroupId(), bean)
                if (setSelected) {
                    val old = DataStore.selectedProxy
                    DataStore.selectedProxy = entity.id
                    DataStore.currentProfile = entity.id
                    ProfileManager.postUpdate(old)
                    if (DataStore.serviceState.canStop) {
                        SagerNet.reloadService()
                    }
                }
            } catch (e: Exception) {
                error = e.readableMessage
            }
            onMainDispatcher {
                if (error != null) {
                    if (isAdded && view != null) {
                        binding.apply {
                            rowEntry.isEnabled = true
                            rowMid.isEnabled = true
                            rowExit.isEnabled = true
                        }
                        showErrorText(error!!)
                    }
                    return@onMainDispatcher
                }
                dismissAllowingStateLoss()
                activity?.snackbar(getString(R.string.chain_wizard_created, chainName))?.show()
            }
        }
    }

    private fun showError(@StringRes res: Int) {
        showErrorText(getString(res))
    }

    private fun showErrorText(text: String) {
        if (!::binding.isInitialized || !isAdded || view == null) return
        binding.wizardError.text = text
        binding.wizardError.visibility = View.VISIBLE
    }
}

private val HOME_KEYWORDS = listOf(
    "家宽", "住宅", "原生", "落地", "专线", "流媒体", "解锁",
    "residential", "home", "isp", "iplc", "streaming", "unlock", "netflix"
)
