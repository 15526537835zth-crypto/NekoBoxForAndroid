package moe.matsuri.nb4a

import android.content.Context
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_ANYTLS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_CHAIN
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_CONFIG
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_HYSTERIA
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_HTTP
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_MIERU
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_NAIVE
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_NEKO
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SHADOWTLS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SOCKS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SSH
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_TROJAN
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_TROJAN_GO
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_TUIC
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_VMESS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_WG
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.getColour
import moe.matsuri.nb4a.proxy.config.ConfigBean

// Settings for all protocols, built-in or plugin
object Protocols {

    // Deduplication

    class Deduplication(
        val bean: AbstractBean, val type: String
    ) {

        fun hash(): String {
            if (bean is ConfigBean) {
                return bean.config
            }
            return bean.serverAddress + bean.serverPort + type
        }

        override fun hashCode(): Int {
            return hash().toByteArray().contentHashCode()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as Deduplication

            return hash() == other.hash()
        }

    }

    // Display

    /**
     * Color for the protocol badge of a profile card. Mirrors the badge colors of
     * the NekoBox Next prototype (VLESS / Hy2 / TUIC / Trojan / SS / VMess / WG / AnyTLS / ...).
     */
    fun Context.getProtocolColor(type: Int, displayType: String? = null): Int {
        val colorRes = when (type) {
            TYPE_VMESS -> if (displayType?.equals("VLESS", ignoreCase = true) == true) {
                R.color.protocol_vless
            } else {
                R.color.protocol_vmess
            }

            TYPE_TROJAN, TYPE_TROJAN_GO -> R.color.protocol_trojan
            TYPE_SS -> R.color.protocol_ss
            TYPE_TUIC -> R.color.protocol_tuic
            TYPE_HYSTERIA -> R.color.protocol_hysteria
            TYPE_WG -> R.color.protocol_wireguard
            TYPE_ANYTLS -> R.color.protocol_anytls
            TYPE_NAIVE -> R.color.protocol_naive
            TYPE_SHADOWTLS -> R.color.protocol_shadowtls
            TYPE_CHAIN -> R.color.protocol_chain
            TYPE_NEKO -> return getColorAttr(android.R.attr.textColorPrimary)
            TYPE_SOCKS, TYPE_HTTP, TYPE_SSH, TYPE_MIERU, TYPE_CONFIG -> R.color.protocol_other
            else -> return getColorAttr(R.attr.accentOrTextSecondary)
        }
        return getColour(colorRes)
    }

    // Test

    fun genFriendlyMsg(msg: String): String {
        val msgL = msg.lowercase()
        return when {
            msgL.contains("timeout") || msgL.contains("deadline") -> {
                app.getString(R.string.connection_test_timeout)
            }

            msgL.contains("refused") || msgL.contains("closed pipe") -> {
                app.getString(R.string.connection_test_refused)
            }

            else -> msg
        }
    }

}