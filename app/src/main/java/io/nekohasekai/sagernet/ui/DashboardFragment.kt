package io.nekohasekai.sagernet.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.text.format.Formatter
import android.view.View
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.preference.OnPreferenceDataStoreChangeListener
import io.nekohasekai.sagernet.databinding.LayoutDashboardBinding
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.getColour
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.ktx.snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.matsuri.nb4a.Protocols.getProtocolColor
import java.util.Locale

/**
 * NekoBox Next: "exit-centric" dashboard home page.
 *
 * Shows the currently selected exit node (protocol badge, latency, big connect button),
 * live connection status (duration, up/down speed, session traffic) and quick actions
 * (URL test current node / chain proxy wizard / route settings). All values come from the
 * real connection state and callbacks of [MainActivity]; nothing here is simulated.
 */
class DashboardFragment : ToolbarFragment(R.layout.layout_dashboard),
    OnPreferenceDataStoreChangeListener, ProfileManager.Listener {

    private lateinit var binding: LayoutDashboardBinding

    private var currentProfile: ProxyEntity? = null
    private var renderedProfileId: Long = -1L
    private var measuredPing: Int? = null
    private var testing = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding = LayoutDashboardBinding.bind(view)
        toolbar.setTitle(R.string.nav_bottom_home)

        binding.dashboardConnect.setOnClickListener {
            (activity as? MainActivity)?.toggleConnection()
        }
        binding.dashboardActionTest.setOnClickListener { testCurrentNode() }
        binding.dashboardActionChain.setOnClickListener {
            ChainWizardDialog().show(parentFragmentManager, ChainWizardDialog.TAG)
        }
        binding.dashboardActionRoute.setOnClickListener {
            (activity as? MainActivity)?.displayFragmentWithId(R.id.nav_route)
        }

        DataStore.configurationStore.registerChangeListener(this)
        ProfileManager.addListener(this)

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main.immediate) {
            while (true) {
                updateLiveStatus()
                delay(1000L)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshProfile()
        updateLiveStatus()
    }

    override fun onDestroyView() {
        DataStore.configurationStore.unregisterChangeListener(this)
        ProfileManager.removeListener(this)
        super.onDestroyView()
    }

    // region data refresh

    private fun refreshProfile() {
        val profile = try {
            ProfileManager.getProfile(DataStore.selectedProxy)
        } catch (e: Exception) {
            null
        }
        currentProfile = profile
        if (profile?.id != renderedProfileId) {
            renderedProfileId = profile?.id ?: -1L
            measuredPing = null
        }
        renderProfile()
    }

    private fun renderProfile() {
        if (!::binding.isInitialized) return
        val context = context ?: return
        val profile = currentProfile

        if (profile == null) {
            binding.dashboardProfileName.setText(R.string.dashboard_no_profile)
            binding.dashboardProfileAddress.setText(R.string.dashboard_no_profile_hint)
            binding.dashboardProtocol.visibility = View.GONE
            binding.dashboardLatency.setText(R.string.dashboard_latency_unknown)
            binding.dashboardLatency.setTextColor(context.getColorAttr(android.R.attr.textColorSecondary))
            ViewCompat.setBackgroundTintList(
                binding.dashboardLatencyDot,
                ColorStateList.valueOf(context.getColour(R.color.protocol_other))
            )
        } else {
            val name = profile.displayName()
            val type = profile.displayType()
            binding.dashboardProfileName.text = name
            binding.dashboardProfileAddress.text = profile.displayAddress()
            binding.dashboardProtocol.text = type
            binding.dashboardProtocol.setTextColor(context.getProtocolColor(profile.type, type))
            binding.dashboardProtocol.visibility = View.VISIBLE

            val ping = measuredPing
            val latencyText: String
            val latencyColor: Int
            when {
                ping != null -> {
                    latencyText = context.getString(R.string.dashboard_latency_value, ping)
                    latencyColor = context.getColour(pingStatusColor(ping))
                }

                profile.status == 1 -> {
                    latencyText = context.getString(R.string.dashboard_latency_value, profile.ping)
                    latencyColor = context.getColour(pingStatusColor(profile.ping))
                }

                profile.status == 2 || profile.status == 3 -> {
                    latencyText = context.getString(R.string.unavailable)
                    latencyColor = context.getColour(R.color.md_status_bad)
                }

                else -> {
                    latencyText = context.getString(R.string.dashboard_latency_unknown)
                    latencyColor = context.getColorAttr(android.R.attr.textColorSecondary)
                }
            }
            binding.dashboardLatency.text = latencyText
            binding.dashboardLatency.setTextColor(latencyColor)
            ViewCompat.setBackgroundTintList(
                binding.dashboardLatencyDot, ColorStateList.valueOf(latencyColor)
            )
        }

        val tx = profile?.tx ?: 0L
        val rx = profile?.rx ?: 0L
        if (profile != null && tx + rx > 0L) {
            binding.dashboardTrafficTotal.text = context.getString(
                R.string.dashboard_traffic_profile_total,
                Formatter.formatFileSize(context, tx),
                Formatter.formatFileSize(context, rx)
            )
        } else {
            binding.dashboardTrafficTotal.setText(R.string.dashboard_traffic_empty)
        }
    }

    private fun updateLiveStatus() {
        if (!::binding.isInitialized) return
        val context = context ?: return
        val activity = activity as? MainActivity ?: return

        updateConnectButton(DataStore.serviceState)
        binding.dashboardState.text = context.getString(stateText(DataStore.serviceState))

        val since = activity.connectedSince
        if (DataStore.serviceState == BaseService.State.Connected && since > 0L) {
            val elapsed = SystemClock.elapsedRealtime() - since
            val totalSeconds = (elapsed / 1000L).coerceAtLeast(0L)
            binding.dashboardDuration.text = String.format(
                Locale.US, "%02d:%02d:%02d",
                totalSeconds / 3600, (totalSeconds % 3600) / 60, totalSeconds % 60
            )
        } else {
            binding.dashboardDuration.setText(R.string.dashboard_duration_idle)
        }

        updateRates(activity.lastTxRate, activity.lastRxRate)
        updateTrafficTotal(activity.lastTxTotal, activity.lastRxTotal)
    }

    private fun updateRates(txRate: Long, rxRate: Long) {
        if (!::binding.isInitialized) return
        val context = context ?: return
        binding.dashboardTxRate.text = "▲  " + context.getString(
            R.string.speed, Formatter.formatFileSize(context, txRate)
        )
        binding.dashboardRxRate.text = "▼  " + context.getString(
            R.string.speed, Formatter.formatFileSize(context, rxRate)
        )
    }

    private fun updateTrafficTotal(txTotal: Long, rxTotal: Long) {
        if (!::binding.isInitialized) return
        val context = context ?: return
        binding.dashboardSessionTraffic.text =
            if (DataStore.serviceState == BaseService.State.Connected || txTotal + rxTotal > 0L) {
                context.getString(
                    R.string.dashboard_traffic_session,
                    Formatter.formatFileSize(context, txTotal),
                    Formatter.formatFileSize(context, rxTotal)
                )
            } else {
                context.getString(R.string.dashboard_traffic_session, "0 B", "0 B")
            }
    }

    private fun stateText(state: BaseService.State) = when (state) {
        BaseService.State.Connecting -> R.string.connecting
        BaseService.State.Connected -> R.string.vpn_connected
        BaseService.State.Stopping -> R.string.stopping
        else -> R.string.not_connected
    }

    private fun updateConnectButton(state: BaseService.State) {
        binding.dashboardConnect.setText(
            when (state) {
                BaseService.State.Connecting -> R.string.dashboard_action_connecting
                BaseService.State.Connected -> R.string.dashboard_action_disconnect
                BaseService.State.Stopping -> R.string.dashboard_action_stopping
                else -> R.string.connect
            }
        )
        binding.dashboardConnect.isEnabled = state.canStop ||
                state == BaseService.State.Stopped || state == BaseService.State.Idle
    }

    private fun pingStatusColor(ping: Int) = when {
        ping <= 0 -> R.color.md_status_good
        ping < 150 -> R.color.md_status_good
        ping < 400 -> R.color.md_status_warn
        else -> R.color.md_status_bad
    }

    // endregion

    private fun testCurrentNode() {
        if (testing) return
        val activity = activity as? MainActivity ?: return
        if (!DataStore.serviceState.connected) {
            activity.snackbar(R.string.dashboard_test_requires_connection).show()
            return
        }
        testing = true
        binding.dashboardActionTest.isEnabled = false
        runOnDefaultDispatcher {
            var result: Int? = null
            var error: String? = null
            try {
                result = activity.urlTest()
            } catch (e: Exception) {
                error = e.readableMessage
            }
            onMainDispatcher {
                testing = false
                if (isAdded && view != null) {
                    binding.dashboardActionTest.isEnabled = true
                    if (result != null) {
                        measuredPing = result
                        renderProfile()
                    }
                    if (error != null) {
                        activity.snackbar(
                            getString(R.string.connection_test_error, error)
                        ).show()
                    }
                }
            }
        }
    }

    // region MainActivity callbacks

    fun onServiceStateChanged(state: BaseService.State) {
        if (!isAdded || view == null || !::binding.isInitialized) return
        updateConnectButton(state)
        updateLiveStatus()
    }

    fun onSpeedUpdate(txRate: Long, rxRate: Long) {
        updateRates(txRate, rxRate)
    }

    fun onTrafficUpdate(txTotal: Long, rxTotal: Long) {
        updateTrafficTotal(txTotal, rxTotal)
    }

    // endregion

    // region listeners

    override fun onPreferenceDataStoreChanged(store: PreferenceDataStore, key: String) {
        if (key != Key.PROFILE_ID) return
        runOnMainDispatcher {
            if (isAdded && view != null) {
                refreshProfile()
                updateLiveStatus()
            }
        }
    }

    override suspend fun onAdd(profile: ProxyEntity) {
        if (profile.id == DataStore.selectedProxy) {
            runOnMainDispatcher {
                if (isAdded && view != null) refreshProfile()
            }
        }
    }

    override suspend fun onUpdated(data: TrafficData) {
        if (data.id != DataStore.selectedProxy) return
        currentProfile?.let {
            it.tx = data.tx
            it.rx = data.rx
        }
        runOnMainDispatcher {
            if (isAdded && view != null) renderProfile()
        }
    }

    override suspend fun onUpdated(profile: ProxyEntity, noTraffic: Boolean) {
        if (profile.id != DataStore.selectedProxy) return
        currentProfile = profile
        runOnMainDispatcher {
            if (isAdded && view != null) renderProfile()
        }
    }

    override suspend fun onRemoved(groupId: Long, profileId: Long) {
        if (profileId == DataStore.selectedProxy) {
            runOnMainDispatcher {
                if (isAdded && view != null) refreshProfile()
            }
        }
    }

    // endregion
}
