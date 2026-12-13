package sk.housenail.manager
import org.junit.Assert.*
import org.junit.Test
class R102CursorGateTest {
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
