package com.example.chisx

import android.content.Context
import org.webrtc.*

class WebRTCManager(
    private val context: Context,
    private val localView: SurfaceViewRenderer,
    private val remoteView: SurfaceViewRenderer,
    private val observer: PeerConnection.Observer
) {
    private lateinit var peerConnectionFactory: PeerConnectionFactory
    private var peerConnection: PeerConnection? = null
    private lateinit var eglBase: EglBase
    private var localVideoTrack: VideoTrack? = null
    private var localAudioTrack: AudioTrack? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSender: RtpSender? = null
    private var audioSender: RtpSender? = null

    private var currentBandwidthMbps = 5.0
    private var currentTier = -1

    private var isFrontCameraActive = true
    private var frontCameraName: String? = null
    private var backCameraName: String? = null

    init {
        initWebRTC()
    }

    private fun initWebRTC() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions()
        )
        eglBase = EglBase.create()
        val options = PeerConnectionFactory.Options()

        val defaultVideoEncoderFactory = DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, false)
        val defaultVideoDecoderFactory = DefaultVideoDecoderFactory(eglBase.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setOptions(options)
            .setVideoEncoderFactory(defaultVideoEncoderFactory)
            .setVideoDecoderFactory(defaultVideoDecoderFactory)
            .createPeerConnectionFactory()

        localView.init(eglBase.eglBaseContext, null)
        localView.setMirror(true)
        remoteView.init(eglBase.eglBaseContext, null)
        remoteView.setMirror(false)

        startCamera()
    }

    private fun startCamera() {
        val surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase.eglBaseContext)
        videoCapturer = createCameraCapturer()
        val videoSource = peerConnectionFactory.createVideoSource(videoCapturer!!.isScreencast)

        videoCapturer?.initialize(surfaceTextureHelper, context, videoSource.capturerObserver)
        videoCapturer?.startCapture(1280, 720, 30)

        localVideoTrack = peerConnectionFactory.createVideoTrack("100", videoSource)
        localVideoTrack?.addSink(localView)
    }

    private fun createCameraCapturer(): VideoCapturer? {
        val enumerator = Camera2Enumerator(context)
        for (deviceName in enumerator.deviceNames) {
            if (enumerator.isFrontFacing(deviceName)) frontCameraName = deviceName
            if (enumerator.isBackFacing(deviceName)) backCameraName = deviceName
        }

        return frontCameraName?.let { enumerator.createCapturer(it, null) }
            ?: backCameraName?.let { enumerator.createCapturer(it, null) }
    }

    fun createPeerConnection() {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
        )
        peerConnection = peerConnectionFactory.createPeerConnection(iceServers, observer)

        val audioSource = peerConnectionFactory.createAudioSource(MediaConstraints())
        localAudioTrack = peerConnectionFactory.createAudioTrack("101", audioSource)
        localAudioTrack?.let { audioSender = peerConnection?.addTrack(it, listOf("ARDAMS")) }

        localVideoTrack?.let { track ->
            videoSender = peerConnection?.addTrack(track, listOf("ARDAMS"))
        }
    }

    fun adjustQuality(bandwidthMbps: Double, forceUpdate: Boolean = false) {
        currentBandwidthMbps = bandwidthMbps

        val tier = when {
            bandwidthMbps >= 20.0 -> 6
            bandwidthMbps >= 12.0 -> 5
            bandwidthMbps >= 4.0 -> 4
            bandwidthMbps >= 1.0 -> 3
            bandwidthMbps >= 0.3 -> 2
            else -> 1
        }

        if (tier == currentTier && !forceUpdate) return
        currentTier = tier

        val targetW: Int; val targetH: Int; val targetFps: Int
        val maxVideoBps: Int; val maxAudioBps: Int

        when (tier) {
            6 -> { targetW = 1920; targetH = 1080; targetFps = 60; maxVideoBps = 15_000_000; maxAudioBps = 32_000 }
            5 -> { targetW = 1920; targetH = 1080; targetFps = 30; maxVideoBps = 8_000_000; maxAudioBps = 32_000 }
            4 -> { targetW = 1280; targetH = 720; targetFps = 30; maxVideoBps = 4_000_000; maxAudioBps = 32_000 }
            3 -> { targetW = 854; targetH = 480; targetFps = 30; maxVideoBps = 2_000_000; maxAudioBps = 32_000 }
            2 -> { targetW = 640; targetH = 360; targetFps = 15; maxVideoBps = 600_000; maxAudioBps = 24_000 }
            else -> { targetW = 320; targetH = 180; targetFps = 10; maxVideoBps = 180_000; maxAudioBps = 16_000 }
        }

        var actualW = targetW
        var actualH = targetH
        var actualFps = targetFps

        val activeCamera = if (isFrontCameraActive) frontCameraName else backCameraName
        val enumerator = Camera2Enumerator(context)
        val supportedFormats = activeCamera?.let { enumerator.getSupportedFormats(it) } ?: emptyList()

        if (supportedFormats.isNotEmpty()) {
            val targetArea = targetW * targetH

            val bestFormat = supportedFormats
                .filter { (it.width * it.height) <= targetArea }
                .maxByOrNull { it.width * it.height }
                ?: supportedFormats.minByOrNull { it.width * it.height }

            if (bestFormat != null) {
                actualW = bestFormat.width
                actualH = bestFormat.height

                val maxHardwareFps = bestFormat.framerate.max / 1000
                actualFps = if (targetFps > maxHardwareFps) maxHardwareFps else targetFps
            }
        }

        try {
            videoCapturer?.changeCaptureFormat(actualW, actualH, actualFps)
        } catch (e: Exception) {}

        videoSender?.let { sender ->
            val parameters = sender.parameters
            for (encoding in parameters.encodings) {
                encoding.maxBitrateBps = maxVideoBps
            }
            sender.parameters = parameters
        }

        audioSender?.let { sender ->
            val parameters = sender.parameters
            for (encoding in parameters.encodings) {
                encoding.maxBitrateBps = maxAudioBps
            }
            sender.parameters = parameters
        }
    }

    private fun enforceSdpConstraints(sdp: String, bandwidthMbps: Double): String {
        var modifiedSdp = sdp
        if (bandwidthMbps < 1.0) {
            modifiedSdp = modifiedSdp.replace(Regex("a=rtcp-fb:\\d+ nack\r\n"), "")
        }
        if (bandwidthMbps >= 4.0) {
            modifiedSdp = modifiedSdp.replace(Regex("a=rtpmap:\\d+ red/90000\r\n"), "")
            modifiedSdp = modifiedSdp.replace(Regex("a=rtpmap:\\d+ ulpfec/90000\r\n"), "")
        }
        return modifiedSdp
    }

    fun createOffer(sdpObserver: SdpObserver) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }
        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                val modifiedSdp = SessionDescription(desc.type, enforceSdpConstraints(desc.description, currentBandwidthMbps))
                peerConnection?.setLocalDescription(SimpleSdpObserver(), modifiedSdp)
                sdpObserver.onCreateSuccess(modifiedSdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) {}
        }, constraints)
    }

    fun createAnswer(sdpObserver: SdpObserver) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }
        peerConnection?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                val modifiedSdp = SessionDescription(desc.type, enforceSdpConstraints(desc.description, currentBandwidthMbps))
                peerConnection?.setLocalDescription(SimpleSdpObserver(), modifiedSdp)
                sdpObserver.onCreateSuccess(modifiedSdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) {}
        }, constraints)
    }

    fun setLocalDescription(desc: SessionDescription) {
        peerConnection?.setLocalDescription(SimpleSdpObserver(), desc)
    }

    fun setRemoteDescription(desc: SessionDescription) {
        peerConnection?.setRemoteDescription(SimpleSdpObserver(), desc)
    }

    fun addIceCandidate(candidate: IceCandidate) {
        peerConnection?.addIceCandidate(candidate)
    }

    fun toggleAudio(isMute: Boolean) {
        localAudioTrack?.setEnabled(!isMute)
    }

    fun toggleVideo(isPause: Boolean) {
        localVideoTrack?.setEnabled(!isPause)
    }

    fun switchCamera() {
        val capturer = videoCapturer as? CameraVideoCapturer ?: return
        capturer.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
                isFrontCameraActive = isFrontCamera
                adjustQuality(currentBandwidthMbps, forceUpdate = true)
            }
            override fun onCameraSwitchError(errorDescription: String?) {}
        })
    }

    fun endCall() {
        peerConnection?.close()
        peerConnection = null
        videoSender = null
        audioSender = null
    }

    fun destroy() {
        peerConnection?.close()
        peerConnection = null
        try {
            videoCapturer?.stopCapture()
        } catch (e: Exception) {}
        videoCapturer?.dispose()
        localVideoTrack?.dispose()
        localAudioTrack?.dispose()
        peerConnectionFactory.dispose()
        eglBase.release()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}