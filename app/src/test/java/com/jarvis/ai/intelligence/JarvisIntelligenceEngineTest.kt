package com.jarvis.ai.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisIntelligenceEngineTest {

    private val engine = JarvisIntelligenceEngine()

    @Test
    fun simpleQuestionUsesSimpleMode() {
        val result = engine.analyze("What is artificial intelligence?")

        assertEquals(JarvisTaskMode.SIMPLE, result.mode)
        assertFalse(result.requiresPlanning)
    }

    @Test
    fun researchRequestUsesResearchMode() {
        val result = engine.analyze("Research the latest news about AI")

        assertEquals(JarvisTaskMode.RESEARCH, result.mode)
        assertTrue(result.requiresPlanning)
    }

    @Test
    fun hindiCallRequestUsesCommunicationMode() {
        val result = engine.analyze("राहुल को कॉल करो")

        assertEquals(JarvisTaskMode.COMMUNICATION, result.mode)
        assertTrue(result.routingInstruction.contains("Do NOT add an extra confirmation"))
    }

    @Test
    fun englishCallRequestUsesCommunicationMode() {
        val result = engine.analyze("Call Rahul")

        assertEquals(JarvisTaskMode.COMMUNICATION, result.mode)
        assertFalse(result.requiresPlanning)
    }

    @Test
    fun multiStepCommunicationRequestRequiresPlanning() {
        val result = engine.analyze("Call Rahul and then turn on the flashlight")

        assertEquals(JarvisTaskMode.COMMUNICATION, result.mode)
        assertTrue(result.requiresPlanning)
        assertTrue(result.routingInstruction.contains("Multi-step communication task detected."))
        assertTrue(result.routingInstruction.contains("without extra confirmation"))
    }

    @Test
    fun directCallDoesNotRequirePlanning() {
        val result = engine.analyze("Call Rahul")

        assertEquals(JarvisTaskMode.COMMUNICATION, result.mode)
        assertFalse(result.requiresPlanning)
        assertTrue(result.routingInstruction.contains("Do NOT add an extra confirmation step."))
    }

    @Test
    fun screenRequestUsesScreenContextMode() {
        val result = engine.analyze("Read my screen")

        assertEquals(JarvisTaskMode.SCREEN_CONTEXT, result.mode)
    }

    @Test
    fun multiStepRequestRequiresPlanning() {
        val result = engine.analyze(
            "Explain photosynthesis and then summarize its importance"
        )

        assertEquals(JarvisTaskMode.MULTI_STEP, result.mode)
        assertTrue(result.requiresPlanning)
    }

    @Test
    fun multiStepDeviceRequestRequiresPlanning() {
        val result = engine.analyze(
            "Turn on the flashlight and then increase the volume"
        )

        assertEquals(JarvisTaskMode.MULTI_STEP, result.mode)
        assertTrue(result.requiresPlanning)
    }

    @Test
    fun deviceRequestUsesDeviceActionMode() {
        val result = engine.analyze("Turn on the flashlight")

        assertEquals(JarvisTaskMode.DEVICE_ACTION, result.mode)
    }

    @Test
    fun instructionsContainTaskMode() {
        val instructions = engine.buildInstructions("Call Rahul")

        assertTrue(instructions.contains("COMMUNICATION"))
        assertTrue(instructions.contains("make_call"))
    }
}
