package com.example.chisx

import com.google.firebase.database.*
import org.webrtc.IceCandidate
import org.webrtc.SessionDescription

class SignalingClient(
    private val meetingID: String,
    private val listener: SignalingListener
) {
    private val db = FirebaseDatabase.getInstance("https://chisx-d079a-default-rtdb.firebaseio.com").getReference("calls").child(meetingID)

    init {
        listenForOffer()
        listenForAnswer()
    }

    fun sendOffer(sdp: SessionDescription) {
        db.child("offer").setValue(mapOf("type" to "offer", "sdp" to sdp.description))
    }

    fun sendAnswer(sdp: SessionDescription) {
        db.child("answer").setValue(mapOf("type" to "answer", "sdp" to sdp.description))
    }

    fun sendIceCandidate(candidate: IceCandidate, isJoin: Boolean) {
        val type = if (isJoin) "calleeCandidates" else "callerCandidates"
        db.child(type).push().setValue(mapOf(
            "serverUrl" to candidate.serverUrl,
            "sdpMid" to candidate.sdpMid,
            "sdpMLineIndex" to candidate.sdpMLineIndex,
            "sdpCandidate" to candidate.sdp
        ))
    }

    private fun listenForOffer() {
        db.child("offer").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val sdp = snapshot.child("sdp").getValue(String::class.java) ?: return
                    listener.onOfferReceived(SessionDescription(SessionDescription.Type.OFFER, sdp))
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    private fun listenForAnswer() {
        db.child("answer").addValueEventListener(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.exists()) {
                    val sdp = snapshot.child("sdp").getValue(String::class.java) ?: return
                    listener.onAnswerReceived(SessionDescription(SessionDescription.Type.ANSWER, sdp))
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    fun listenForIceCandidates(isJoin: Boolean) {
        val type = if (isJoin) "callerCandidates" else "calleeCandidates"
        db.child(type).addChildEventListener(object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val sdpMid = snapshot.child("sdpMid").getValue(String::class.java) ?: return
                val sdpMLineIndex = snapshot.child("sdpMLineIndex").getValue(Int::class.java) ?: return
                val sdpCandidate = snapshot.child("sdpCandidate").getValue(String::class.java) ?: return
                listener.onIceCandidateReceived(IceCandidate(sdpMid, sdpMLineIndex, sdpCandidate))
            }
            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {}
        })
    }

    interface SignalingListener {
        fun onOfferReceived(description: SessionDescription)
        fun onAnswerReceived(description: SessionDescription)
        fun onIceCandidateReceived(candidate: IceCandidate)
    }
}