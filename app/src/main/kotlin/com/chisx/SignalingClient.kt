package com.example.chisx

import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject

class SignalingClient(
    private val serverUrl: String,
    private val myId: String,
    private val listener: Listener
) {
    interface Listener {
        fun onIncomingCall(fromId: String)
        fun onOfferReceived(fromId: String, sdp: String)
        fun onAnswerReceived(sdp: String)
        fun onIceCandidateReceived(sdpMid: String, sdpMLineIndex: Int, candidate: String)
        fun onHangUp()
        fun onError(message: String)
    }

    private val client = OkHttpClient()
    private var ws: WebSocket? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun connect() {
        val request = Request.Builder().url(serverUrl).build()
        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                send(JSONObject().apply {
                    put("type", "register")
                    put("user_id", myId)
                })
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.getString("type")) {
                        "registered" -> listener.onError("registered") // reuse for status
                        "call"       -> listener.onIncomingCall(msg.getString("from"))
                        "offer"      -> listener.onOfferReceived(
                            msg.getString("from"),
                            msg.getJSONObject("sdp").getString("sdp")
                        )
                        "answer"     -> listener.onAnswerReceived(
                            msg.getJSONObject("sdp").getString("sdp")
                        )
                        "ice_candidate" -> {
                            val ice = msg.getJSONObject("candidate")
                            listener.onIceCandidateReceived(
                                ice.getString("sdpMid"),
                                ice.getInt("sdpMLineIndex"),
                                ice.getString("candidate")
                            )
                        }
                        "hang_up"    -> listener.onHangUp()
                        "error"      -> listener.onError(msg.getString("message"))
                    }
                } catch (e: Exception) {
                    listener.onError("parse error: ${e.message}")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onError("connection failed: ${t.message}")
            }
        })
    }

    fun sendCall(toId: String) = send(JSONObject().apply {
        put("type", "call")
        put("from", myId)
        put("to", toId)
    })

    fun sendOffer(toId: String, sdp: String) = send(JSONObject().apply {
        put("type", "offer")
        put("from", myId)
        put("to", toId)
        put("sdp", JSONObject().put("sdp", sdp).put("type", "offer"))
    })

    fun sendAnswer(toId: String, sdp: String) = send(JSONObject().apply {
        put("type", "answer")
        put("from", myId)
        put("to", toId)
        put("sdp", JSONObject().put("sdp", sdp).put("type", "answer"))
    })

    fun sendIceCandidate(toId: String, sdpMid: String, sdpMLineIndex: Int, candidate: String) =
        send(JSONObject().apply {
            put("type", "ice_candidate")
            put("from", myId)
            put("to", toId)
            put("candidate", JSONObject().apply {
                put("sdpMid", sdpMid)
                put("sdpMLineIndex", sdpMLineIndex)
                put("candidate", candidate)
            })
        })

    fun sendHangUp(toId: String) = send(JSONObject().apply {
        put("type", "hang_up")
        put("from", myId)
        put("to", toId)
    })

    private fun send(json: JSONObject) {
        ws?.send(json.toString())
    }

    fun disconnect() {
        ws?.close(1000, "bye")
        scope.cancel()
        client.dispatcher.executorService.shutdown()
    }
}
