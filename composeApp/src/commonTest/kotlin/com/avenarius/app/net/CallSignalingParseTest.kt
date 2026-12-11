package com.avenarius.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Validates the STAGE-2 `transmitted-data` extractors against the real messages
 * captured from a genuine call (see example_code/max_call_stage2_messages.json).
 */
class CallSignalingParseTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test
    fun parsesRealOfferSdp() {
        val msg =
            obj(
                """
                {"data":{"sdp":{"type":"offer","sdp":"v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\na=group:BUNDLE 0 1\r\n"},"capabilities":"1"},
                 "notification":"transmitted-data","participantType":"USER","participantId":910186980129,"type":"notification"}
                """.trimIndent(),
            )
        val sdp = parseTransmittedSdp(msg)!!
        assertEquals("offer", sdp.type)
        assertEquals(910186980129L, sdp.participantId)
        assertTrue(sdp.sdp.startsWith("v=0"))
        assertTrue(sdp.sdp.contains("a=group:BUNDLE 0 1"))
        // A candidate-only message must not be mistaken for SDP.
        assertNull(parseTransmittedCandidate(msg))
    }

    @Test
    fun parsesRealIceCandidate() {
        val msg =
            obj(
                """
                {"data":{"candidate":{"candidate":"candidate:468136283 1 udp 658217562 155.212.198.75 43210 typ host generation 0 ufrag QkY7cvEnWvc34HO network-id 1 network-cost 10","sdpMid":"0","usernameFragment":"QkY7cvEnWvc34HO","sdpMLineIndex":0}},
                 "notification":"transmitted-data","participantId":910186980129,"type":"notification"}
                """.trimIndent(),
            )
        val c = parseTransmittedCandidate(msg)!!
        assertEquals("0", c.sdpMid)
        assertEquals(0, c.sdpMLineIndex)
        assertEquals(910186980129L, c.participantId)
        assertTrue(c.candidate.contains("155.212.198.75 43210 typ host"))
        assertNull(parseTransmittedSdp(msg))
    }

    @Test
    fun parsesFlatSdpAndDefaultsItsType() {
        val sdp =
            assertNotNull(
                parseTransmittedSdp(obj("""{"data":{"sdp":"v=0"},"senderId":"31","participantType":"SERVER"}""")),
            )

        assertEquals(CallSignaling.RemoteSdp("offer", "v=0", 31, "SERVER"), sdp)
    }

    @Test
    fun rejectsMissingOrInvalidSdpBodies() {
        listOf(
            """{"data":[]}""",
            """{"data":{"sdp":{"type":"answer"}}}""",
            """{"data":{"sdp":" "}}""",
            """{"data":{"sdp":42}}""",
        ).forEach { input -> assertNull(parseTransmittedSdp(obj(input)), input) }
    }

    @Test
    fun combinesSingleAndBatchedIceCandidatesInOrder() {
        val message =
            obj(
                """
                {
                  "participantId": 12,
                  "data": {
                    "candidate": {"candidate":" a=candidate:one ","sdpMid":"audio","sdpMLineIndex":"0"},
                    "candidates": [
                      {"sdp":"candidate:two","participantId":"23","sdpMLineIndex":1},
                      {"candidate":"candidate:three","participantId":0,"sdpMLineIndex":"invalid"},
                      {"candidate":" a= "},
                      {"sdpMid":"video"},
                      42
                    ]
                  }
                }
                """.trimIndent(),
            )
        val expected =
            listOf(
                CallSignaling.RemoteCandidate("candidate:one", "audio", 0, 12),
                CallSignaling.RemoteCandidate("candidate:two", null, 1, 23),
                CallSignaling.RemoteCandidate("candidate:three", null, null, 12),
            )

        assertEquals(expected, parseTransmittedCandidates(message))
        assertEquals(expected.first(), parseTransmittedCandidate(message))
    }

    @Test
    fun acceptsFlatIceAndRejectsUnsupportedCandidateShapes() {
        val message = obj("""{"peerId":15,"data":{"candidate":"candidate:flat","sdpMid":"0"}}""")
        assertEquals(listOf(CallSignaling.RemoteCandidate("candidate:flat", "0", null, 15)), parseTransmittedCandidates(message))

        listOf("""{"data":null}""", """{"data":{"candidate":true}}""", """{"data":{"candidates":{}}}""")
            .forEach { input -> assertTrue(parseTransmittedCandidates(obj(input)).isEmpty(), input) }
    }

    @Test
    fun extractsParticipantIdsFromMixedPayloadWithoutDuplicatingOrIncludingSelf() {
        val message =
            obj(
                """
                {
                  "participantIds": [17,"20",null,{},0],
                  "participants": [
                    20, {"id":21,"connected":false}, {"participantId":22,"accepted":false},
                    {"userId":"23","status":"active"}, {"id":24,"state":"RINGING"},
                    {"participantId":25}, {"id":26,"status":null}, {}
                  ],
                  "participant": {"id":27,"status":"ringing"}
                }
                """.trimIndent(),
            )

        assertEquals(listOf(20L, 23L, 25L, 26L), extractParticipantIds(message, excludeId = 17))
        assertEquals(listOf(27L), extractParticipantIds(obj("""{"participant":{"id":27,"state":"connected"}}""")))
    }

    @Test
    fun filtersConversationPeersByConnectionStateAndFallsBackToTopLevelList() {
        val message =
            obj(
                """
                {
                  "conversation": {"participants":[
                    {"id":17,"state":"CONNECTED"}, {"participantId":"18","status":"accepted"},
                    {"userId":19,"connected":true}, {"id":20,"accepted":"true"},
                    {"id":18,"state":"ACTIVE"}, {"id":21,"state":"RINGING"},
                    {"id":0,"connected":true}, {"connected":true}, 22
                  ]},
                  "participants": [{"id":33,"state":"CONNECTED"}]
                }
                """.trimIndent(),
            )

        assertEquals(listOf(18L, 19L, 20L), extractConnectedConversationPeers(message, excludeId = 17))
        assertEquals(listOf(33L), extractConnectedConversationPeers(obj("""{"participants":[{"id":33,"state":"ACTIVE"}]}""")))
        assertTrue(extractConnectedConversationPeers(obj("""{"conversation":null,"participants":{}}""")).isEmpty())
    }
}
