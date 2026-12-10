package moe.shizuku.manager.utils

import moe.shizuku.manager.utils.ShizukuStateMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ShizukuStateMachineLogicTest {

    @Before
    fun setUp() {
        ShizukuStateMachine.set(State.STOPPED)
    }

    @Test
    fun `nextStateOnDead transitions RUNNING to CRASHED`() {
        assertEquals(State.CRASHED, ShizukuStateMachine.nextStateOnDead(State.RUNNING))
    }

    @Test
    fun `nextStateOnDead transitions STOPPING to STOPPED`() {
        assertEquals(State.STOPPED, ShizukuStateMachine.nextStateOnDead(State.STOPPING))
    }

    @Test
    fun `nextStateOnDead preserves STARTING, STOPPED, and CRASHED`() {
        assertEquals(State.STARTING, ShizukuStateMachine.nextStateOnDead(State.STARTING))
        assertEquals(State.STOPPED, ShizukuStateMachine.nextStateOnDead(State.STOPPED))
        assertEquals(State.CRASHED, ShizukuStateMachine.nextStateOnDead(State.CRASHED))
    }

    @Test
    fun `setDead updates state from RUNNING to CRASHED and STOPPING to STOPPED`() {
        ShizukuStateMachine.set(State.RUNNING)
        assertTrue(ShizukuStateMachine.isRunning())
        assertFalse(ShizukuStateMachine.isDead())

        ShizukuStateMachine.setDead()
        assertEquals(State.CRASHED, ShizukuStateMachine.get())
        assertFalse(ShizukuStateMachine.isRunning())
        assertTrue(ShizukuStateMachine.isDead())

        ShizukuStateMachine.set(State.STOPPING)
        ShizukuStateMachine.setDead()
        assertEquals(State.STOPPED, ShizukuStateMachine.get())
        assertTrue(ShizukuStateMachine.isDead())
    }

    @Test
    fun `listeners receive initial state and subsequent distinct transitions`() {
        val observed = mutableListOf<State>()
        val listener: (State) -> Unit = { observed += it }

        ShizukuStateMachine.addListener(listener)
        try {
            ShizukuStateMachine.set(State.STARTING)
            ShizukuStateMachine.set(State.STARTING)
            ShizukuStateMachine.set(State.RUNNING)
            ShizukuStateMachine.setDead()
        } finally {
            ShizukuStateMachine.removeListener(listener)
        }

        assertEquals(
            listOf(State.STOPPED, State.STARTING, State.RUNNING, State.CRASHED),
            observed
        )
    }
}
