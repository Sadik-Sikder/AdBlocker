package com.adblocker

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Blocks ads by filtering DNS.
 *
 * The VPN only routes one fake address (VIRTUAL_DNS) and tells Android to use it as the
 * DNS server, so normal traffic never passes through this app. Each DNS lookup arrives here
 * as a raw IPv4/UDP packet: ad domains get an NXDOMAIN ("doesn't exist") answer, and
 * everything else is forwarded to a real DNS server.
 */
class AdBlockVpnService : VpnService() {

  companion object {
    const val ACTION_START = "com.adblocker.START"
    const val ACTION_STOP = "com.adblocker.STOP"

    private const val TAG = "AdBlockVpn"
    private const val VPN_ADDRESS = "10.111.222.1"
    private const val VIRTUAL_DNS = "10.111.222.2"
    private val UPSTREAM_DNS = listOf("1.1.1.1", "8.8.8.8")
    private const val MAX_DNS_RESPONSE = 4096

    // Block lists in android/app/src/main/assets. StevenBlack (MIT) and OISD big (GPL-3.0).
    private val BLOCKLIST_FILES = listOf("hosts.txt", "oisd.txt")

    /** True from the moment blocking is requested until it is stopped or fails to start. */
    @Volatile
    var isRunning = false
      private set

    // Set isRunning right away: the service starts a moment later, and the screen may ask
    // for the state in between (e.g. when returning from the VPN permission dialog).
    fun requestStart(context: Context) {
      isRunning = true
      context.startService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_START))
    }

    fun requestStop(context: Context) {
      isRunning = false
      context.startService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_STOP))
    }

    // Loaded once per process; about 280k domains from BLOCKLIST_FILES.
    @Volatile
    private var blocklist: Set<String>? = null
  }

  private var tun: ParcelFileDescriptor? = null
  private var worker: Thread? = null
  private var forwarder: ExecutorService? = null

  @Volatile
  private var active = false

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopVpn()
      stopSelf()
      return START_NOT_STICKY
    }
    // ACTION_START, a system restart (null intent) or Always-on VPN all start blocking.
    startVpn()
    return START_STICKY
  }

  override fun onRevoke() {
    // The user turned the VPN off from system settings or another VPN took over.
    stopVpn()
    stopSelf()
  }

  override fun onDestroy() {
    stopVpn()
    super.onDestroy()
  }

  private fun startVpn() {
    if (tun != null) return

    val iface =
      try {
        Builder()
          .setSession("AdBlocker")
          .addAddress(VPN_ADDRESS, 32)
          .addDnsServer(VIRTUAL_DNS)
          .addRoute(VIRTUAL_DNS, 32)
          .setMtu(MAX_DNS_RESPONSE + 100)
          .setBlocking(false)
          .establish()
      } catch (e: Exception) {
        Log.e(TAG, "Could not create VPN", e)
        null
      }

    if (iface == null) {
      // VPN permission missing or revoked.
      isRunning = false
      stopSelf()
      return
    }

    tun = iface
    active = true
    isRunning = true
    forwarder = Executors.newFixedThreadPool(8)
    worker = Thread({ runLoop(iface) }, "AdBlockVpn").also { it.start() }
  }

  private fun stopVpn() {
    active = false
    isRunning = false
    forwarder?.shutdownNow()
    forwarder = null
    try {
      tun?.close()
    } catch (_: Exception) {
    }
    tun = null
    worker = null
  }

  private fun runLoop(iface: ParcelFileDescriptor) {
    val list = blocklist ?: loadBlocklist().also { blocklist = it }
    Log.i(TAG, "Blocking ${list.size} domains")

    val input = FileInputStream(iface.fileDescriptor)
    val output = FileOutputStream(iface.fileDescriptor)
    val packet = ByteArray(32767)
    val pollFd = StructPollfd().apply {
      fd = iface.fileDescriptor
      events = OsConstants.POLLIN.toShort()
    }

    try {
      while (active) {
        try {
          // Wait at most 1s so the loop notices when the VPN is stopped.
          if (Os.poll(arrayOf(pollFd), 1000) == 0) continue
        } catch (e: ErrnoException) {
          if (e.errno == OsConstants.EINTR) continue
          throw e
        }
        if (pollFd.revents.toInt() and (OsConstants.POLLERR or OsConstants.POLLHUP) != 0) break

        val length = input.read(packet)
        if (length > 0) handlePacket(packet.copyOf(length), list, output)
      }
    } catch (e: Exception) {
      if (active) Log.e(TAG, "VPN loop stopped", e)
    }
  }

  private fun handlePacket(packet: ByteArray, list: Set<String>, output: FileOutputStream) {
    val query = DnsPacket.parseQuery(packet) ?: return // Not an IPv4/UDP DNS query: drop it.

    if (query.domain != null && isBlocked(query.domain, list)) {
      // Watch with: adb logcat -s AdBlockVpn
      Log.d(TAG, "Blocked ${query.domain}")
      writePacket(output, query.buildResponse(DnsPacket.blockedAnswer(query.dnsPayload)))
      return
    }

    // Verbose level, so it only shows with: adb logcat AdBlockVpn:V *:S
    if (query.domain != null) Log.v(TAG, "Allowed ${query.domain}")

    val pool = forwarder ?: return
    try {
      pool.execute {
        val answer = forward(query.dnsPayload) ?: return@execute
        if (active) writePacket(output, query.buildResponse(answer))
      }
    } catch (_: Exception) {
      // Pool shut down while stopping.
    }
  }

  /** Sends the DNS query to a real server outside the VPN and returns its answer. */
  private fun forward(dnsPayload: ByteArray): ByteArray? {
    for (server in UPSTREAM_DNS) {
      try {
        DatagramSocket().use { socket ->
          // Without protect() this socket would loop back into our own VPN.
          if (!protect(socket)) return null
          socket.soTimeout = 3000
          socket.send(
            DatagramPacket(dnsPayload, dnsPayload.size, InetAddress.getByName(server), 53),
          )
          val reply = DatagramPacket(ByteArray(MAX_DNS_RESPONSE), MAX_DNS_RESPONSE)
          socket.receive(reply)
          return reply.data.copyOf(reply.length)
        }
      } catch (e: Exception) {
        if (!active) return null
        Log.w(TAG, "DNS server $server failed: ${e.message}")
      }
    }
    return null
  }

  private fun writePacket(output: FileOutputStream, packet: ByteArray) {
    try {
      synchronized(output) { output.write(packet) }
    } catch (e: Exception) {
      if (active) Log.w(TAG, "Could not write DNS answer", e)
    }
  }

  /** Blocks the domain and any subdomain of a listed domain (not whole top-level domains). */
  private fun isBlocked(domain: String, list: Set<String>): Boolean {
    var current = domain
    while (true) {
      if (current in list) return true
      val dot = current.indexOf('.')
      if (dot < 0 || current.indexOf('.', dot + 1) < 0) return false
      current = current.substring(dot + 1)
    }
  }

  /** Loads every list in BLOCKLIST_FILES into one set. Each entry also blocks its subdomains. */
  private fun loadBlocklist(): Set<String> {
    val domains = HashSet<String>(400_000)
    for (file in BLOCKLIST_FILES) {
      val before = domains.size
      try {
        assets.open(file).bufferedReader().useLines { lines ->
          for (raw in lines) parseListLine(raw)?.let(domains::add)
        }
      } catch (e: Exception) {
        Log.e(TAG, "Could not read $file", e)
      }
      Log.i(TAG, "$file added ${domains.size - before} domains")
    }
    return domains
  }

  /**
   * Accepts both list formats:
   * hosts file ("0.0.0.0 ads.example.com", StevenBlack) and one domain per line (OISD).
   */
  private fun parseListLine(raw: String): String? {
    val line = raw.substringBefore('#').trim()
    if (line.isEmpty()) return null
    val space = line.indexOfFirst { it == ' ' || it == '\t' }
    val domain =
      if (space < 0) {
        line.removePrefix("*.")
      } else {
        if (line.substring(0, space) != "0.0.0.0") return null
        line.substring(space).trim().split(' ', '\t').first()
      }.lowercase()
    return domain.takeIf { it != "0.0.0.0" && it.contains('.') }
  }
}
