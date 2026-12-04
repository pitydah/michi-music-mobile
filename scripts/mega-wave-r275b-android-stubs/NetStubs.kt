package android.net
open class Network
class NetworkCapabilities {
    fun hasTransport(value: Int): Boolean = value == TRANSPORT_WIFI
    companion object { const val TRANSPORT_WIFI=1 }
}
class LinkAddress(val address: java.net.InetAddress)
class LinkProperties(val linkAddresses: List<LinkAddress> = emptyList(), val interfaceName: String? = null)
open class ConnectivityManager {
    open val activeNetwork: Network? get() = null
    open fun getNetworkCapabilities(network: Network): NetworkCapabilities? = null
    open fun getLinkProperties(network: Network): LinkProperties? = null
}
