package com.example.chisx

import android.content.Context
import org.webrtc.*

class WebRTCManager(
    private val context: Context,
    private val localView: SurfaceViewRenderer,
    private val remoteView: SurfaceViewRenderer,
    private val onIceCandidate: (IceCandidate) -> Unit,
    private val onRemoteStream: (MediaStream) -> Unit
) {
    private lateinit var factory: PeerConnectionFactory
    private lateinit var eglBase: EglBase
    private var peerConnection: PeerConnection? = null
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSender: RtpSender? = null
    private var audioSender: RtpSender? = null
    private var currentTier = -1
    private var isFrontCamera = true

    init {
        initFactory()
        initViews()
        startLocalCapture()
    }

    private fun initFactory() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions
                .builder(context)
                .createInitializationOptions()
        )
        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private fun initViews() {
        localView.init(eglBase.eglBaseContext, null)
        localView.setMirror(true)
        remoteView.init(eglBase.eglBaseContext, null)
        remoteView.setMirror(false)
    }

    private fun startLocalCapture() {
        val enumerator = Camera2Enumerator(context)
        val cameraName = enumerator.deviceNames
            .firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: return

        videoCapturer = enumerator.createCapturer(cameraName, null) as? CameraVideoCapturer
        val helper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
        val videoSource = factory.createVideoSource(false)
        videoCapturer?.initialize(helper, context, videoSource.capturerObserver)
        videoCapturer?.startCapture(1280, 720, 30)

        localVideoTrack = factory.createVideoTrack("v0", videoSource)
        localVideoTrack?.addSink(localView)

        val audioSource = factory.createAudioSource(MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("echoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("noiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("autoGainControl", "true"))
        })
        localAudioTrack = factory.createAudioTrack("a0", audioSource)
    }

    fun createPeerConnection(): PeerConnection? {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peerConnection = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                onIceCandidate(candidate)
            }
            override fun onAddStream(stream: MediaStream) {
                onRemoteStream(stream)
            }
            override fun onTrack(transceiver: RtpTransceiver?) {
                transceiver?.receiver?.track()?.let { track ->
                    if (track is VideoTrack) track.addSink(remoteView)
                }
            }
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        })

        val streamId = "chisx_stream"
        localAudioTrack?.let { peerConnection?.addTrack(it, listOf(streamId))?.also { s -> audioSender = s } }
        localVideoTrack?.let { peerConnection?.addTrack(it, listOf(streamId))?.also { s -> videoSender = s } }

        return peerConnection
    }

    fun createOffer(onSuccess: (SessionDescription) -> Unit) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }
        peerConnection?.createOffer(sdpObserver { sdp ->
            peerConnection?.setLocalDescription(simpleSdpObserver(), sdp)
            onSuccess(sdp)
        }, constraints)
    }

    fun createAnswer(onSuccess: (SessionDescription) -> Unit) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }
        peerConnection?.createAnswer(sdpObserver { sdp ->
            peerConnection?.setLocalDescription(simpleSdpObserver(), sdp)
            onSuccess(sdp)
        }, constraints)
    }

    fun setRemoteDescription(sdp: SessionDescription) {
        peerConnection?.setRemoteDescription(simpleSdpObserver(), sdp)
    }

    fun addIceCandidate(candidate: IceCandidate) {
        peerConnection?.addIceCandidate(candidate)
    }

    fun applyQualityProfile(profile: QualityProfile) {
        val tier = AdaptiveQuality.getTier(
            profile.videoBps / 1_000_000.0, 0.0, 0.0
        )
        if (tier == currentTier) return
        currentTier = tier

        try { videoCapturer?.changeCaptureFormat(profile.width, profile.height, profile.fps) }
        catch (e: Exception) {}

        videoSender?.parameters = videoSender?.parameters?.also { params ->
            params.encodings.forEach { it.maxBitrateBps = profile.videoBps }
        }
        audioSender?.parameters = audioSender?.parameters?.also { params ->
            params.encodings.forEach { it.maxBitrateBps = profile.audioBps }
        }
    }

    fun toggleAudio(mute: Boolean) { localAudioTrack?.setEnabled(!mute) }
    fun toggleVideo(pause: Boolean) { localVideoTrack?.setEnabled(!pause) }

    fun switchCamera() {
        videoCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFront: Boolean) { isFrontCamera = isFront }
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    fun hangUp() {
        peerConnection?.close()
        peerConnection = null
    }

    fun destroy() {
        hangUp()
        try { videoCapturer?.stopCapture() } catch (e: Exception) {}
        videoCapturer?.dispose()
        localVideoTrack?.dispose()
        localAudioTrack?.dispose()
        factory.dispose()
        eglBase.release()
        localView.release()
        remoteView.release()
    }

    private fun sdpObserver(onSuccess: (SessionDescription) -> Unit) = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) { onSuccess(sdp) }
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    private fun simpleSdpObserver() = object : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
