// SPDX-License-Identifier: MIT
#pragma once

#include "HiResDspProcessor.h"
#include "LockFreeRingBuffer.h"
#include "OboeCompat.h"

#include <atomic>
#include <cstdint>
#include <memory>
#include <vector>

namespace sonora {

struct HiResStreamConfig {
    int32_t sampleRate = 96000;
    int32_t channelCount = 2;
    int32_t bitDepth = 24;
    bool preferExclusive = true;
    bool bitPerfectBypass = false;
    int32_t bufferBursts = 2;
    size_t ringBufferFrames = 65536;
};

struct OboeTelemetry {
    bool isOpen = false;
    bool isPlaying = false;
    bool isExclusive = false;
    bool isBitPerfect = false;
    int32_t sampleRate = 0;
    int32_t channelCount = 0;
    int32_t framesPerBurst = 0;
    int32_t bufferSizeInFrames = 0;
    int32_t xRunCount = 0;
    uint64_t ringUnderrunCount = 0;
    uint64_t reconnectCount = 0;
    int64_t framesRendered = 0;
    double estimatedLatencyMs = 0.0;
};

/**
 * @brief Native Google Oboe Hi-Res audio output engine with automatic Exclusive->Shared fallback,
 * lock-free ring buffer, optional 10-band EQ / ReplayGain DSP, live spectrogram capture tap,
 * and automatic stream recovery on ErrorDisconnected (e.g., USB DAC unplug/replug).
 */
class OboeAudioEngine : public oboe::AudioStreamDataCallback,
                        public oboe::AudioStreamErrorCallback {
public:
    OboeAudioEngine();
    ~OboeAudioEngine() override;

    bool openStream(const HiResStreamConfig& config);
    void closeStream();
    bool start();
    bool pause();
    void stop();

    size_t pushPcmFloat(const float* interleavedFrames, size_t numFrames);
    void clearBuffers();

    void setBitPerfectBypass(bool enabled);
    void setBandGainDb(size_t bandIndex, float gainDb);
    void setReplayGainDb(float replayGainDb);
    void setVolume(float linearGain);
    float getVolume() const;
    size_t getActiveChannelCount() const;

    /**
     * @brief Copies recent mono samples captured from the output tap for live spectrogram rendering.
     */
    size_t copyCaptureSamples(float* outMono, size_t maxSamples);

    OboeTelemetry getTelemetry() const;

    // oboe::AudioStreamDataCallback
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames
    ) override;

    // oboe::AudioStreamErrorCallback
    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

#ifdef OBOE_HOST_TEST
    std::shared_ptr<oboe::AudioStream> getStreamForTest() const { return mStream; }
#endif

private:
    bool openStreamInternal(const HiResStreamConfig& config);

    HiResStreamConfig mConfig{};
    std::shared_ptr<oboe::AudioStream> mStream;
    std::unique_ptr<LockFreeRingBuffer> mRingBuffer;
    std::unique_ptr<LockFreeRingBuffer> mCaptureBuffer;
    HiResDspProcessor mDsp;

    std::atomic<bool> mIsOpen{false};
    std::atomic<bool> mIsPlaying{false};
    std::atomic<bool> mIsExclusive{false};
    std::atomic<float> mVolume{1.0f};
    std::atomic<int64_t> mFramesRendered{0};
    std::atomic<uint64_t> mReconnectCount{0};
};

}  // namespace sonora
