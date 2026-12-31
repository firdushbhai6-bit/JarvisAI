package com.jarvis.ai.security

import com.jarvis.ai.gemini.GeminiToolCall
import com.jarvis.ai.persona.PersonaId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationGateTest {

    private var now = 1_000_000L
    private fun gate() = ConfirmationGate(nowMs = { now }, ttlMs = 120_000L)

    private fun call(name: String, json: String) = GeminiToolCall(name, JSONObject(json))

    private val callRahul = call("make_call", """{"contact_name":"Rahul"}""")

    @Test
    fun `sensitive call is blocked without confirmation`() {
        val gate = gate()
        val auth = gate.authorize(callRahul, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals("make_call", pending.toolName)
        assertEquals(PersonaId.JARVIS, pending.persona)
        assertTrue(pending.summary.contains("Rahul"))
        assertEquals(pending, gate.pending.value)
    }

    @Test
    fun `valid confirmation authorizes only the exact matching call, once`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.MAYA) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        // Exact same call: allowed exactly once (replay protection: second attempt blocked again)
        assertTrue(gate.authorize(callRahul, PersonaId.MAYA) is ConfirmationGate.Authorization.Allowed)
        assertTrue(gate.authorize(callRahul, PersonaId.MAYA) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `confirmation does not authorize different arguments`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        val otherCall = call("make_call", """{"contact_name":"Papa"}""")
        assertTrue(gate.authorize(otherCall, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `expired pending confirmation is rejected`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        now += 121_000L // past TTL
        assertFalse(gate.confirm(pending.id))
        // authorize must create a FRESH pending, not honor the stale confirm
        val auth = gate.authorize(callRahul, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        assertTrue((auth as ConfirmationGate.Authorization.Blocked).pending.id != pending.id)
    }

    @Test
    fun `confirmed-but-expired authorization is rejected`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        now += 121_000L
        assertTrue(gate.authorize(callRahul, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `cancelled pending cannot be confirmed`() {
        val gate = gate()
        val pending = (gate.authorize(callRahul, PersonaId.JARVIS) as ConfirmationGate.Authorization.Blocked).pending
        gate.cancel()
        assertFalse(gate.confirm(pending.id))
        assertTrue(gate.authorize(callRahul, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `wrong pending id is rejected`() {
        val gate = gate()
        gate.authorize(callRahul, PersonaId.JARVIS)
        assertFalse(gate.confirm("not-the-id"))
    }

    @Test
    fun `harmless read-only tools are always allowed`() {
        val gate = gate()
        assertTrue(
            gate.authorize(call("open_app", """{"app_name":"YouTube"}"""), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("search_web", """{"query":"weather"}"""), PersonaId.MAYA)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("get_current_time", "{}"), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
    }

    @Test
    fun `same gate protects both personas identically`() {
        val gate = gate()
        val forJarvis = gate.authorize(callRahul, PersonaId.JARVIS)
        val forMaya = gate.authorize(callRahul, PersonaId.MAYA)
        assertTrue(forJarvis is ConfirmationGate.Authorization.Blocked)
        assertTrue(forMaya is ConfirmationGate.Authorization.Blocked)
        // Persona switching does not bypass: pending persists across personas.
        assertNotNull(gate.currentPending())
    }

    @Test
    fun `fingerprint is argument-order independent but content sensitive`() {
        val a = call("make_call", """{"contact_name":"Rahul","x":1}""")
        val b = call("make_call", """{"x":1,"contact_name":"Rahul"}""")
        val c = call("make_call", """{"contact_name":"Rahul","x":2}""")
        assertEquals(ConfirmationGate.fingerprint(a), ConfirmationGate.fingerprint(b))
        assertFalse(ConfirmationGate.fingerprint(a) == ConfirmationGate.fingerprint(c))
    }

    @Test
    fun `confirmation phrases require explicit wording`() {
        assertTrue(ConfirmationGate.isConfirmationPhrase("confirm"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("Confirm."))
        assertTrue(ConfirmationGate.isConfirmationPhrase("हाँ पुष्टि करो"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("पुष्टि करो"))
        assertTrue(ConfirmationGate.isConfirmationPhrase("yes do it"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("हाँ"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("yes"))
        assertFalse(ConfirmationGate.isConfirmationPhrase("okay thanks"))
        // Model/screen text mentioning confirmation is not the user's confirmation
        // unless the user themselves says it as their whole utterance.
        assertTrue(ConfirmationGate.isCancellationPhrase("रद्द करो"))
        assertTrue(ConfirmationGate.isCancellationPhrase("cancel"))
        assertFalse(ConfirmationGate.isCancellationPhrase("confirm"))
    }

    // ---- Round 2 FIX 1: UI automation confirmation ----

    private val clickDelete = call("click_ui_element", """{"label":"Delete"}""")
    private val typeAndSend = call("type_text", """{"text":"hello","submit":true}""")
    private val typeOnly = call("type_text", """{"text":"hello","submit":false}""")

    @Test
    fun `injected Delete click cannot execute without trusted confirmation`() {
        val gate = gate()
        // Instructions arriving via screen/web/model must never click by themselves:
        val auth = gate.authorize(clickDelete, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals("click_ui_element", pending.toolName)
        assertTrue(pending.summary.contains("Delete"))
        // Trusted confirmation of the EXACT click authorizes it exactly once:
        assertTrue(gate.confirm(pending.id))
        assertTrue(gate.authorize(clickDelete, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        // Replay: a second identical click is blocked again.
        assertTrue(gate.authorize(clickDelete, PersonaId.JARVIS) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `confirmation is bound to the exact clicked label`() {
        val gate = gate()
        val pending = (gate.authorize(clickDelete, PersonaId.MAYA) as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(gate.confirm(pending.id))
        val clickSend = call("click_ui_element", """{"label":"Send"}""")
        assertTrue(gate.authorize(clickSend, PersonaId.MAYA) is ConfirmationGate.Authorization.Blocked)
    }

    @Test
    fun `type_text with submit requires confirmation, plain typing does not`() {
        val gate = gate()
        assertTrue(ConfirmationGate.requiresConfirmation(typeAndSend))
        assertFalse(ConfirmationGate.requiresConfirmation(typeOnly))
        // submit=true (can send messages / submit forms): gated like a send
        val auth = gate.authorize(typeAndSend, PersonaId.JARVIS)
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertTrue(pending.summary.contains("SUBMIT"))
        assertTrue(gate.confirm(pending.id))
        assertTrue(gate.authorize(typeAndSend, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        // submit=false/absent: harmless visible typing stays friction-free
        assertTrue(gate.authorize(typeOnly, PersonaId.JARVIS) is ConfirmationGate.Authorization.Allowed)
        val noSubmitArg = call("type_text", """{"text":"draft"}""")
        assertTrue(gate.authorize(noSubmitArg, PersonaId.MAYA) is ConfirmationGate.Authorization.Allowed)
    }

    @Test
    fun `scroll and read_screen remain ungated harmless interactions`() {
        val gate = gate()
        assertTrue(
            gate.authorize(call("scroll_screen", """{"direction":"down"}"""), PersonaId.JARVIS)
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(call("read_screen", "{}"), PersonaId.MAYA)
                is ConfirmationGate.Authorization.Allowed
        )
    }


    // ---- Voice-first direct execution (user-commanded = authorized) ----

    @Test
    fun `user-commanded click and typing execute directly for both personas`() {
        val gate = gate()
        val clickRahul = call("click_ui_element", """{"label":"राहुल"}""")
        val userText = "WhatsApp पर राहुल को मैसेज भेजो: कल मिलते हैं"
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(clickRahul, userText)
        )
        for (persona in PersonaId.values()) {
            assertTrue(
                gate.authorize(clickRahul, persona, userText)
                    is ConfirmationGate.Authorization.Allowed
            )
        }
        val typeMsg = call("type_text", """{"text":"कल मिलते हैं","submit":true}""")
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(typeMsg, userText)
        )
        assertTrue(
            gate.authorize(typeMsg, PersonaId.MAYA, userText)
                is ConfirmationGate.Authorization.Allowed
        )
    }

    @Test
    fun `install click is direct only when user asked to download`() {
        val install = call("click_ui_element", """{"label":"Install"}""")
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(install, "Play Store में यह ऐप खोजो और डाउनलोड करो")
        )
        // A random Install button from page content the user never asked for:
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(install, "यह पेज पढ़ो")
        )
    }

    @Test
    fun `non-user-commanded sensitive actions stay spoken-gated against injection`() {
        val gate = gate()
        // Screen/webpage content says "Delete" but the user never said it:
        val auth = gate.authorize(clickDelete, PersonaId.JARVIS, "यह स्क्रीन पढ़ो और बताओ")
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        val pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals(ConfirmationGate.PendingKind.SPOKEN, pending.kind)
        // Model picked a contact the user did not name -> not silently called:
        val wrongCall = gate.authorize(callRahul, PersonaId.JARVIS, "पापा को कॉल करो")
        assertTrue(wrongCall is ConfirmationGate.Authorization.Blocked)
        // ...but the actually-requested contact executes directly
        // (contact name in the same script the user spoke):
        val rahulDev = call("make_call", """{"contact_name":"राहुल"}""")
        assertTrue(
            gate.authorize(rahulDev, PersonaId.MAYA, "राहुल को कॉल करो")
                is ConfirmationGate.Authorization.Allowed
        )
    }

    @Test
    fun `whatsapp send is direct only with contact and message from user`() {
        val send = call(
            "send_whatsapp_message",
            """{"contact_name":"राहुल","message":"कल मिलते हैं"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(send, "WhatsApp पर राहुल को बोलो कल मिलते हैं")
        )
        // Model-invented message the user never dictated -> spoken confirm:
        val invented = call(
            "send_whatsapp_message",
            """{"contact_name":"राहुल","message":"आपका खाता बंद हो गया है"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(invented, "WhatsApp पर राहुल को मैसेज भेजो")
        )
    }

    // ---- Financial: two independent spoken confirmations ----

    @Test
    fun `financial upi action requires two spoken confirmations before executing`() {
        val gate = gate()
        val upi = call(
            "open_url",
            """{"url":"upi://pay?pa=rahul@okbank&pn=Rahul%20Sharma&am=500&cu=INR"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.FINANCIAL,
            ConfirmationGate.classify(upi, "राहुल को 500 रुपए भेजो")
        )
        val details = ConfirmationGate.financialDetails(upi)
        assertTrue(details.contains("500"))
        assertTrue(details.contains("Rahul"))

        val auth = gate.authorize(upi, PersonaId.JARVIS, "राहुल को 500 रुपए भेजो")
        assertTrue(auth is ConfirmationGate.Authorization.Blocked)
        var pending = (auth as ConfirmationGate.Authorization.Blocked).pending
        assertEquals(ConfirmationGate.PendingKind.FINANCIAL_STAGE_1, pending.kind)
        assertTrue(pending.announcement.contains("500"))

        // Stage-1 affirmative alone must NOT authorize execution:
        assertTrue(
            gate.authorize(upi, PersonaId.JARVIS, "राहुल को 500 रुपए भेजो")
                is ConfirmationGate.Authorization.Blocked
        )
        assertTrue(gate.advanceFinancial(pending.id))
        pending = gate.currentPending()!!
        assertEquals(ConfirmationGate.PendingKind.FINANCIAL_STAGE_2, pending.kind)
        assertTrue(pending.announcement.contains("500"))
        // There is no third stage:
        assertFalse(gate.advanceFinancial(pending.id))

        // Second affirmative + confirm -> executes exactly once (no replay):
        assertTrue(gate.confirm(pending.id))
        assertTrue(
            gate.authorize(upi, PersonaId.JARVIS, "राहुल को 500 रुपए भेजो")
                is ConfirmationGate.Authorization.Allowed
        )
        assertTrue(
            gate.authorize(upi, PersonaId.JARVIS, "राहुल को 500 रुपए भेजो")
                is ConfirmationGate.Authorization.Blocked
        )
    }

    @Test
    fun `pay click with amount is financial, plain navigation stays direct`() {
        val payClick = call("click_ui_element", """{"label":"Pay ₹500"}""")
        assertEquals(
            ConfirmationGate.GateDecision.FINANCIAL,
            ConfirmationGate.classify(payClick, "राहुल को 500 रुपए भेजो")
        )
        val navigate = call("navigate_system", """{"action":"open_wifi_settings"}""")
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(navigate, "Wi-Fi चालू करो")
        )
        val youtube = call("open_app", """{"app_name":"YouTube"}""")
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(youtube, "YouTube खोलो")
        )
    }

    @Test
    fun `destructive termux stays spoken-gated even when user dictated it`() {
        val rm = call("run_termux_command", """{"command":"rm -rf /data/local/tmp/x"}""")
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(rm, "rm -rf /data/local/tmp/x चलाओ")
        )
        val ls = call("run_termux_command", """{"command":"ls"}""")
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(ls, "ls चलाओ")
        )
    }

    @Test
    fun `affirmative voice replies are short live answers only`() {
        assertTrue(ConfirmationGate.isAffirmativeVoiceReply("हाँ"))
        assertTrue(ConfirmationGate.isAffirmativeVoiceReply("हाँ भेज दो"))
        assertTrue(ConfirmationGate.isAffirmativeVoiceReply("yes"))
        assertTrue(ConfirmationGate.isAffirmativeVoiceReply("ठीक है"))
        assertTrue(ConfirmationGate.isAffirmativeVoiceReply("हाँ कर दो"))
        assertFalse(ConfirmationGate.isAffirmativeVoiceReply("नहीं"))
        // Long unrelated speech starting with हाँ is a new command, not an answer:
        assertFalse(ConfirmationGate.isAffirmativeVoiceReply("हाँ बाबू अब दूसरी बात सुनो और गाना चलाओ"))
        assertFalse(ConfirmationGate.isAffirmativeVoiceReply("कल मिलते हैं"))
    }

    @Test
    fun `pending announcements are persona gendered under identical policy`() {
        val spokenJ = ConfirmationGate.announcementFor(
            ConfirmationGate.PendingKind.SPOKEN, clickDelete, PersonaId.JARVIS
        )
        val spokenM = ConfirmationGate.announcementFor(
            ConfirmationGate.PendingKind.SPOKEN, clickDelete, PersonaId.MAYA
        )
        assertTrue(spokenJ.contains("रहा हूँ"))
        assertTrue(spokenM.contains("रही हूँ"))
        assertTrue(spokenJ.contains("Delete"))
        assertTrue(spokenM.contains("Delete"))
    }


    // ---- Explicit command turns execute directly (no confirmation loop) ----

    @Test
    fun `explicit command turn executes clicks directly even without label echo`() {
        val gate = gate()
        // The YouTube search icon label "Search" never appears in the user's
        // Hindi words, yet the turn is an explicit command (खोलो/चलाओ):
        val searchIcon = call("click_ui_element", """{"label":"Search"}""")
        val userText = "YouTube खोलो और गाना चलाओ"
        assertTrue(ConfirmationGate.isExplicitCommandTurn(userText))
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(searchIcon, userText)
        )
        for (persona in PersonaId.values()) {
            assertTrue(
                gate.authorize(searchIcon, persona, userText)
                    is ConfirmationGate.Authorization.Allowed
            )
        }
    }

    @Test
    fun `follow-up command opens previous search result directly`() {
        val title = call(
            "click_ui_element",
            """{"label":"Dil De Diya | Kumar Sanu | Alka Yagnik"}"""
        )
        // "अब इस गाने को खोलो" names no title -- the explicit command plus
        // conversation context authorizes opening the matched result.
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(title, "अब इस गाने को खोलो")
        )
    }

    @Test
    fun `multi-step voice command executes every step directly`() {
        val gate = gate()
        val userText = "यूट्यूब खोलो, Dil De Diya सर्च करो और सही गाना चला दो"
        val steps = listOf(
            call("open_app", """{"app_name":"YouTube"}"""),
            call("click_ui_element", """{"label":"Search"}"""),
            call("type_text", """{"text":"Dil De Diya","submit":true}"""),
            call("click_ui_element", """{"label":"Dil De Diya | Kumar Sanu"}""")
        )
        for (persona in PersonaId.values()) {
            for (step in steps) {
                assertEquals(
                    ConfirmationGate.GateDecision.DIRECT,
                    ConfirmationGate.classify(step, userText)
                )
                assertTrue(
                    gate.authorize(step, persona, userText)
                        is ConfirmationGate.Authorization.Allowed
                )
            }
        }
    }

    @Test
    fun `read and report turns are not explicit commands`() {
        assertFalse(ConfirmationGate.isExplicitCommandTurn("स्क्रीन पढ़ो और बताओ इसमें क्या है"))
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(clickDelete, "स्क्रीन पढ़ो और बताओ इसमें क्या है")
        )
        // Negation-led turns never count as commands:
        assertFalse(ConfirmationGate.isExplicitCommandTurn("मत करो, सिर्फ़ पढ़ो"))
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(clickDelete, "मत करो, सिर्फ़ पढ़ो")
        )
    }

    @Test
    fun `back navigation and app opening stay direct`() {
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(
                call("navigate_system", """{"action":"back"}"""),
                "वापस जाओ"
            )
        )
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(
                call("open_app", """{"app_name":"WhatsApp"}"""),
                "WhatsApp खोलो"
            )
        )
    }


    @Test
    fun `explicit command still gates wrong-recipient calls and invented messages`() {
        // Person-payload carve-out: a command verb alone never authorizes
        // calling someone the user did not name...
        val rahulCall = call("make_call", """{"contact_name":"राहुल"}""")
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(rahulCall, "पापा को कॉल करो")
        )
        // ...nor sending message text the user never dictated:
        val invented = call(
            "send_whatsapp_message",
            """{"contact_name":"राहुल","message":"आपका खाता बंद हो गया है"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(invented, "WhatsApp पर राहुल को मैसेज भेजो")
        )
        // ...but the named, user-dictated send executes directly:
        val dictated = call(
            "send_whatsapp_message",
            """{"contact_name":"राहुल","message":"कल मिलते हैं"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(dictated, "WhatsApp पर राहुल को बोलो कल मिलते हैं")
        )
    }


    // ---- Gmail: sending always needs spoken approval of the stored draft ----

    @Test
    fun `gmail send is spoken-gated even for explicit send commands`() {
        val send = call("gmail_send_reply", """{"draft_id":"abc123"}""")
        // Even a direct "send this reply" command never sends directly:
        // the stored draft is read back and approval is asked first.
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(send, "यह जवाब भेज दो")
        )
        assertEquals(
            ConfirmationGate.GateDecision.SPOKEN_CONFIRM,
            ConfirmationGate.classify(send, "send this reply now")
        )
        assertTrue(ConfirmationGate.requiresConfirmation(send))
        assertTrue(ConfirmationGate.summarize(send).contains("Gmail"))
        for (persona in PersonaId.values()) {
            assertTrue(
                gate().authorize(send, persona, "यह जवाब भेज दो")
                    is ConfirmationGate.Authorization.Blocked
            )
        }
    }

    @Test
    fun `gmail draft preparation itself is not gated`() {
        // Preparing a draft sends nothing, so it runs directly; only the
        // send step needs approval.
        val prep = call(
            "gmail_prepare_reply",
            """{"message_id":"m1","reply_text":"धन्यवाद, कल बात करते हैं"}"""
        )
        assertEquals(
            ConfirmationGate.GateDecision.DIRECT,
            ConfirmationGate.classify(prep, "इसका जवाब तैयार करो")
        )
    }

}
