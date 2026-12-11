/*
 * SPDX-FileCopyrightText: 2025 Albert Vaca Cintora <albertvaka@gmail.com>
 * Modified for mars-link, 2026.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
package com.marslinux.link

import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert
import org.junit.Test

class PairingHandlerTest {
    @Test
    fun acceptPairingRequiresIncomingRequest() {
        val device = mockk<Device>(relaxed = true)
        val handler = PairingHandler(device, mockk(relaxed = true), PairingHandler.PairState.NotPaired)

        handler.acceptPairing()

        Assert.assertEquals(PairingHandler.PairState.NotPaired, handler.state)
        verify(exactly = 0) { device.sendPacket(any(), any()) }
    }

    @Test
    fun cancelPairingRequiresPairingInProgress() {
        val device = mockk<Device>(relaxed = true)
        val callback = mockk<PairingHandler.PairingCallback>(relaxed = true)
        val handler = PairingHandler(device, callback, PairingHandler.PairState.Paired)

        handler.cancelPairing()

        Assert.assertEquals(PairingHandler.PairState.Paired, handler.state)
        verify(exactly = 0) { device.sendPacket(any()) }
        verify(exactly = 0) { callback.pairingFailed(any()) }
    }
}
