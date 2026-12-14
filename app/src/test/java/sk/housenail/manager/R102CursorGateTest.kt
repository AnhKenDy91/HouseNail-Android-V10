package sk.housenail.manager
import org.junit.Assert.*
import org.junit.Test
class R102CursorGateTest {
    @Test fun realtimeConnectAndHandshakeHaveSeparateDeadlines() {
        val lease = R108RealtimeLease()
        lease.connecting(1000L)
        assertFalse(lease.expired(15999L))
        assertTrue(lease.expired(16000L))
        assertFalse(lease.verified)
        lease.opened(2000L)
        assertFalse(lease.expired(9999L))
        assertTrue(lease.expired(10000L))
        assertFalse(lease.verified)
    }

    @Test fun validProtocolFrameKeepsOriginalHardLeaseWithoutExtendingIt() {
        val lease = R108RealtimeLease()
        lease.connecting(1000L)
        lease.opened(2000L)
        lease.validFrame()
        assertTrue(lease.verified)
        assertFalse(lease.expired(101999L))
        lease.validFrame()
        assertTrue(lease.expired(102000L))
        lease.reset()
        assertFalse(lease.verified)
        lease.connecting(200000L)
        lease.validFrame()
        assertFalse(lease.verified)
        assertTrue(lease.expired(215000L))
    }

    @Test fun reconnectAndDuplicate() {
        val gate=R102CursorGate()
        val a="a".repeat(64); val b="b".repeat(64)
        assertTrue(gate.accept("ready",a))
        assertFalse(gate.accept("ready",a))
        assertFalse(gate.accept("change",a))
        assertTrue(gate.accept("change",b))
        assertFalse(gate.accept("other",a))
        assertFalse(gate.accept("ready","invalid"))
        assertFalse(gate.valid("ready", a + "\n"))
        assertFalse(gate.valid("ready", "A".repeat(64)))
        assertFalse(gate.valid("ready", "é".repeat(64)))
        assertFalse(gate.valid("ready", "a".repeat(63)))
        assertTrue(gate.valid("ready", a))
        gate.reset()
        assertTrue(gate.accept("ready",b))
    }
}
