package com.adblocker

/**
 * Minimal IPv4 + UDP + DNS handling: just enough to read the domain from a DNS query
 * and wrap a DNS answer back into a packet the phone's network stack accepts.
 */
class DnsPacket
private constructor(
  private val sourceIp: ByteArray,
  private val destinationIp: ByteArray,
  private val sourcePort: Int,
  /** The DNS message inside the UDP packet. */
  val dnsPayload: ByteArray,
  /** Queried domain in lowercase, or null if it could not be read. */
  val domain: String?,
) {

  /** Builds an IPv4/UDP packet that answers this query, sent "from" the virtual DNS server. */
  fun buildResponse(answer: ByteArray): ByteArray {
    val ipHeader = 20
    val udpHeader = 8
    val total = ipHeader + udpHeader + answer.size
    val out = ByteArray(total)

    // IPv4 header
    out[0] = 0x45 // version 4, header length 20 bytes
    putShort(out, 2, total)
    out[6] = 0x40 // don't fragment
    out[8] = 64 // TTL
    out[9] = 17 // UDP
    System.arraycopy(destinationIp, 0, out, 12, 4) // swap: reply comes from the DNS server
    System.arraycopy(sourceIp, 0, out, 16, 4)
    putShort(out, 10, ipChecksum(out, ipHeader))

    // UDP header (checksum 0 = not used, which IPv4 allows)
    putShort(out, ipHeader, 53)
    putShort(out, ipHeader + 2, sourcePort)
    putShort(out, ipHeader + 4, udpHeader + answer.size)

    System.arraycopy(answer, 0, out, ipHeader + udpHeader, answer.size)
    return out
  }

  companion object {
    /** Returns the DNS query in this packet, or null if it is not an IPv4/UDP query to port 53. */
    fun parseQuery(packet: ByteArray): DnsPacket? {
      if (packet.size < 20 || (packet[0].toInt() shr 4) != 4) return null
      val ipHeader = (packet[0].toInt() and 0x0F) * 4
      if (packet[9].toInt() != 17) return null // not UDP

      val totalLength = minOf(getShort(packet, 2), packet.size)
      if (totalLength < ipHeader + 8 + 12) return null
      if (getShort(packet, ipHeader + 2) != 53) return null

      val payload = packet.copyOfRange(ipHeader + 8, totalLength)
      return DnsPacket(
        sourceIp = packet.copyOfRange(12, 16),
        destinationIp = packet.copyOfRange(16, 20),
        sourcePort = getShort(packet, ipHeader),
        dnsPayload = payload,
        domain = readQuestionName(payload),
      )
    }

    /** NXDOMAIN answer: copies the query's header and question, with no answer records. */
    fun blockedAnswer(query: ByteArray): ByteArray {
      val questionEnd = questionEnd(query) ?: 12
      val out = query.copyOf(questionEnd)
      out[2] = (0x80 or (query[2].toInt() and 0x79)).toByte() // response, same opcode and RD
      out[3] = (0x80 or 3).toByte() // recursion available, NXDOMAIN
      putShort(out, 4, if (questionEnd > 12) 1 else 0) // one question
      putShort(out, 6, 0)
      putShort(out, 8, 0)
      putShort(out, 10, 0)
      return out
    }

    private fun readQuestionName(dns: ByteArray): String? {
      if (getShort(dns, 4) < 1) return null
      val labels = mutableListOf<String>()
      var i = 12
      while (i < dns.size) {
        val len = dns[i].toInt() and 0xFF
        if (len == 0) return labels.joinToString(".").lowercase().ifEmpty { null }
        if (len and 0xC0 != 0 || i + 1 + len > dns.size) return null // compressed or broken
        labels.add(String(dns, i + 1, len, Charsets.US_ASCII))
        i += 1 + len
      }
      return null
    }

    /** Offset just after the first question (name + type + class). */
    private fun questionEnd(dns: ByteArray): Int? {
      var i = 12
      while (i < dns.size) {
        val len = dns[i].toInt() and 0xFF
        if (len == 0) return (i + 5).takeIf { it <= dns.size }
        if (len and 0xC0 != 0) return null
        i += 1 + len
      }
      return null
    }

    private fun getShort(b: ByteArray, at: Int): Int =
      ((b[at].toInt() and 0xFF) shl 8) or (b[at + 1].toInt() and 0xFF)

    private fun putShort(b: ByteArray, at: Int, value: Int) {
      b[at] = (value shr 8).toByte()
      b[at + 1] = value.toByte()
    }

    private fun ipChecksum(b: ByteArray, length: Int): Int {
      var sum = 0
      for (i in 0 until length step 2) sum += getShort(b, i)
      while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
      return sum.inv() and 0xFFFF
    }
  }
}
