package com.jarvis.ai.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaSwitchParserTest {

    // ---- Anchored addressing (Hindi) ----

    @Test
    fun `hindi name alone switches to maya`() {
        val sw = PersonaSwitchParser.parse("माया", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `hindi address with request switches and keeps remainder`() {
        val sw = PersonaSwitchParser.parse("माया, मेरी बात सुनो", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("मेरी बात सुनो", sw?.remainder)
    }

    @Test
    fun `hindi jarvis address switches back from maya`() {
        val sw = PersonaSwitchParser.parse("जार्विस सुनो", PersonaId.MAYA)
        assertEquals(PersonaId.JARVIS, sw?.target)
        assertEquals("सुनो", sw?.remainder)
    }

    // ---- English / Hinglish ----

    @Test
    fun `english maya listen to me switches`() {
        val sw = PersonaSwitchParser.parse("Maya, listen to me", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("listen to me", sw?.remainder)
    }

    @Test
    fun `switch to maya phrase`() {
        val sw = PersonaSwitchParser.parse("Switch to Maya", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `back to jarvis phrase`() {
        val sw = PersonaSwitchParser.parse("Back to Jarvis", PersonaId.MAYA)
        assertEquals(PersonaId.JARVIS, sw?.target)
    }

    @Test
    fun `hinglish maya ko bhejo with trailing request`() {
        val sw = PersonaSwitchParser.parse("माया को भेजो, YouTube खोलो", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertTrue(sw?.remainder?.contains("खोलो") == true)
    }

    @Test
    fun `hindi maya se jarvis par aao`() {
        val sw = PersonaSwitchParser.parse("माया से जार्विस पर आओ", PersonaId.MAYA)
        assertEquals(PersonaId.JARVIS, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `hey maya greeting prefix`() {
        val sw = PersonaSwitchParser.parse("Hey Maya, open YouTube", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        // Note: the parser lowercases Latin text, so the remainder is lowercase.
        assertEquals("open youtube", sw?.remainder)
    }

    // ---- Mere mentions must NEVER switch ----

    @Test
    fun `mere mention in middle of sentence does not switch`() {
        assertNull(PersonaSwitchParser.parse("मुझे माया पसंद है", PersonaId.JARVIS))
        assertNull(PersonaSwitchParser.parse("I really like Maya's voice", PersonaId.JARVIS))
        assertNull(PersonaSwitchParser.parse("jarvis is a great name", PersonaId.MAYA))
    }

    @Test
    fun `statement about the name does not switch`() {
        assertNull(PersonaSwitchParser.parse("माया एक नाम है", PersonaId.JARVIS))
        assertNull(PersonaSwitchParser.parse("Maya is a name", PersonaId.JARVIS))
    }

    @Test
    fun `ordinary requests do not switch`() {
        assertNull(PersonaSwitchParser.parse("YouTube खोलो", PersonaId.JARVIS))
        assertNull(PersonaSwitchParser.parse("open YouTube please", PersonaId.MAYA))
        // Anchored addressing ("माया का गाना सुनाओ" = "Maya, sing a song") DOES switch:
        assertEquals(
            PersonaId.MAYA,
            PersonaSwitchParser.parse("माया का गाना सुनाओ", PersonaId.JARVIS)?.target
        )
    }

    @Test
    fun `same persona address is not a switch`() {
        // While MAYA is active, "माया, सुनो" is just her wake addressing.
        assertNull(PersonaSwitchParser.parse("माया, सुनो", PersonaId.MAYA))
        assertNull(PersonaSwitchParser.parse("Jarvis, listen", PersonaId.JARVIS))
    }

    // ---- Master requirement: exact switch wording, both directions ----

    @Test
    fun `jarvis active - jarvis maya ko bulao devanagari`() {
        val sw = PersonaSwitchParser.parse("जार्विस, माया को बुलाओ।", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `jarvis active - tum chale jao maya ko bhejo devanagari`() {
        val sw = PersonaSwitchParser.parse("जार्विस, तुम चले जाओ, माया को भेजो।", PersonaId.JARVIS)
        assertEquals(PersonaId.MAYA, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `maya active - maya jarvis ko bulao devanagari`() {
        val sw = PersonaSwitchParser.parse("माया, जार्विस को बुलाओ।", PersonaId.MAYA)
        assertEquals(PersonaId.JARVIS, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `maya active - tum chali jao jarvis ko bhejo devanagari`() {
        val sw = PersonaSwitchParser.parse("माया, तुम चली जाओ, जार्विस को भेजो।", PersonaId.MAYA)
        assertEquals(PersonaId.JARVIS, sw?.target)
        assertEquals("", sw?.remainder)
    }

    @Test
    fun `hinglish latin switch phrases both directions`() {
        assertEquals(
            PersonaId.MAYA,
            PersonaSwitchParser.parse("Jarvis Maya ko bulao", PersonaId.JARVIS)?.target
        )
        assertEquals(
            PersonaId.JARVIS,
            PersonaSwitchParser.parse("Maya Jarvis ko bhejo", PersonaId.MAYA)?.target
        )
        assertEquals(
            PersonaId.MAYA,
            PersonaSwitchParser.parse("Maya ko bhejo", PersonaId.JARVIS)?.target
        )
    }
}
