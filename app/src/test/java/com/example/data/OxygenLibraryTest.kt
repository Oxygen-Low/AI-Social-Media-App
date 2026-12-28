package com.example.data

import java.util.Base64
import javax.crypto.AEADBadTagException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OxygenLibraryTest {
    @Test
    fun readsWebCryptoTransferAndRejectsModifiedCiphertext() {
        // Fixed Web Crypto fixture with a 12-byte IV followed by ciphertext and GCM tag.
        val bytes = Base64.getDecoder().decode(
            "AAAAAAAAAAAAAAAAtYUpSSgNGEw9Fb7x05e/IlADa6tFlwhY89eb5wNjR/24aItOLCaSHm3KN0UqaRTNZQyqmOCZUxIJHXOHx2kYJfKp7gpAigEVAvzDwnuzJtLIxjrE4uKEQYnOeURufPsYHNhb7wfou0M6kofnjViIWckwzoRHQ4iWEanDa+BjT2YmEbaVDKiTk0qhlcW8tLT3POd6ggUAgGpZWYQ="
        )
        val row = OxygenLibrary.decrypt(bytes, ByteArray(32)).single()
        assertEquals("Maya", row.name)
        assertEquals("海", row.lore)
        assertEquals("", row.image)
        bytes[0] = 1
        assertThrows(AEADBadTagException::class.java) { OxygenLibrary.decrypt(bytes, ByteArray(32)) }
    }
}
