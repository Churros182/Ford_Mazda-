package com.app.flasher.profiles

import java.security.MessageDigest

interface SeedKeyStrategy {
    val id: String
    val description: String
    fun computeKey(seed: ByteArray, securityLevel: Int = 0x01, fixedBytes: ByteArray? = null): ByteArray
}

/**
 * Algoritmo estándar Ford/Mazda de 3 bytes basado en LFSR de 24 bits (polinomio 0xC541A9)
 * utilizado en PCM150F, SIM28, EMS2204, MED17, Denso/Mitsubishi Skyactiv y módulos BCM/IPC/ABS.
 */
class FordMazda3ByteSeedKeyStrategy(
    override val id: String = STRATEGY_ID,
    private val defaultFixedKey: ByteArray = byteArrayOf(0x0B, 0x02, 0x07, 0x09, 0x0D)
) : SeedKeyStrategy {

    companion object {
        const val STRATEGY_ID = "FORD_MAZDA_3BYTE_LFSR"
    }

    override val description: String = "Ford/Mazda 3-Byte LFSR (UDS 0x27)"

    override fun computeKey(seed: ByteArray, securityLevel: Int, fixedBytes: ByteArray?): ByteArray {
        require(seed.size >= 3) { "La semilla de 3 bytes requiere al menos 3 bytes (recibido: ${seed.size})" }
        val secret = fixedBytes ?: defaultFixedKey
        val s1 = seed[0].toInt() and 0xFF
        val s2 = seed[1].toInt() and 0xFF
        val s3 = seed[2].toInt() and 0xFF

        val challenge = ByteArray(8)
        challenge[0] = s1.toByte()
        challenge[1] = s2.toByte()
        challenge[2] = s3.toByte()
        for (i in 0 until 5) {
            challenge[3 + i] = secret[i % secret.size]
        }

        var v1: Long = 0xC541A9L
        for (b in challenge) {
            var byteVal = b.toInt() and 0xFF
            for (bit in 0 until 8) {
                val carry = ((v1 and 1L) xor ((byteVal and 1).toLong())) != 0L
                v1 = v1 ushr 1
                if (carry) {
                    v1 = v1 xor 0x90920AL
                }
                byteVal = byteVal ushr 1
            }
        }

        val mixed = v1 xor ((securityLevel.toLong() and 0xFF) shl 16)
        val k1 = ((mixed ushr 4) and 0xFF).toByte()
        val k2 = (((mixed ushr 20) and 0x0F) or ((mixed ushr 8) and 0xF0)).toByte()
        val k3 = (((mixed ushr 12) and 0xFF) xor 0x3C).toByte()
        return byteArrayOf(k1, k2, k3)
    }
}

/**
 * Algoritmo extendido de 12 a 16 bytes para plataformas modernas Ford/Mazda (Bosch MG1/MD1, FNV2, CAN-FD 2020+).
 */
class Extended12To16ByteSeedKeyStrategy(
    override val id: String = STRATEGY_ID
) : SeedKeyStrategy {

    companion object {
        const val STRATEGY_ID = "MODERN_EXTENDED_12_16_BYTE"
    }

    override val description: String = "Ford/Mazda Modern 12/16-Byte Challenge-Response (MG1/MD1)"

    override fun computeKey(seed: ByteArray, securityLevel: Int, fixedBytes: ByteArray?): ByteArray {
        require(seed.size >= 8) { "La semilla extendida requiere al menos 8 bytes (recibido: ${seed.size})" }
        val targetLen = if (seed.size >= 16) 16 else 12
        val domainSalt = fixedBytes ?: "FMF_STN_MG1_FNV2_KEY".toByteArray(Charsets.US_ASCII)

        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(byteArrayOf(securityLevel.toByte()))
            update(seed)
            update(domainSalt)
        }.digest()

        return digest.copyOf(targetLen)
    }
}

/**
 * Algoritmo legacy FEPS / SCP para Ford EEC-V (1996–2004) sobre J1850 PWM.
 */
class FepsScpLegacySeedKeyStrategy(
    override val id: String = STRATEGY_ID
) : SeedKeyStrategy {

    companion object {
        const val STRATEGY_ID = "FEPS_SCP_LEGACY"
    }

    override val description: String = "Ford EEC-V Legacy FEPS / J1850 PWM"

    override fun computeKey(seed: ByteArray, securityLevel: Int, fixedBytes: ByteArray?): ByteArray {
        require(seed.size >= 2) { "La semilla FEPS/SCP requiere al menos 2 bytes (recibido: ${seed.size})" }
        return if (seed.size == 2) {
            val word = ((seed[0].toInt() and 0xFF) shl 8) or (seed[1].toInt() and 0xFF)
            val keyWord = ((word xor 0x5A3C) + 0x1D2F) and 0xFFFF
            byteArrayOf(((keyWord ushr 8) and 0xFF).toByte(), (keyWord and 0xFF).toByte())
        } else {
            val s0 = seed[0].toInt() and 0xFF
            val s1 = seed[1].toInt() and 0xFF
            val s2 = seed[2].toInt() and 0xFF
            val k0 = (s0 xor 0xA5) and 0xFF
            val k1 = ((s1 + 0x4B) xor s0) and 0xFF
            val k2 = ((s2 xor 0x39) + (securityLevel and 0x0F)) and 0xFF
            byteArrayOf(k0.toByte(), k1.toByte(), k2.toByte())
        }
    }
}
