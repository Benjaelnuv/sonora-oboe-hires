// SPDX-License-Identifier: MIT
#include "OboeAudioEngine.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace sonora {

OboeAudioEngine::OboeAudioEngine()
    : mDsp(96000.0, 2) {
    mRingBuffer = std::make_unique<LockFreeRingBuffer>(65536, 2);
    mCaptureBuffer = std::make_unique<LockFreeRingBuffer>(16384, 1);
}

OboeAudioEngine::~OboeAudioEngine() {
    closeStream();
}

bool OboeAudioEngine::openStream(const HiResStreamConfig& config) {
    closeStream();
    mConfig = config;
    mConfig.sampleRate = std::clamp(config.sampleRate, 8000, 384000);
    mConfig.channelCount = std::clamp(config.channelCount, 1, 8);
    mConfig.bufferBursts = std::clamp(config.bufferBursts, 1, 8);

    mRingBuffer = std::make_unique<LockFreeRingBuffer>(
        std::max<size_t>(4096, mConfig.ringBufferFrames),
        static_cast<size_t>(mConfig.channelCount)
    );
    mCaptureBuffer = std::make_unique<LockFreeRingBuffer>(16384, 1);

    mDsp.configure(static_cast<double>(mConfig.sampleRate),
                   static_cast<size_t>(mConfig.channelCount));
    mDsp.setBitPerfectBypass(mConfig.bitPerfectBypass);

    mFramesRendered.store(0, std::memory_order_relaxed);
    return openStreamInternal(mConfig);
}

bool OboeAudioEngine::openStreamInternal(const HiResStreamConfig& config) {
    auto tryOpen = [&](oboe::SharingMode sharingMode) -> oboe::Result {
        oboe::AudioStreamBuilder builder;
        builder.setDirection(oboe::Direction::Output)
               ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
               ->setSharingMode(sharingMode)
               ->setFormat(oboe::AudioFormat::Float)
               ->setChannelCount(config.channelCount)
               ->setSampleRate(config.sampleRate)
               ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Best)
               ->setUsage(oboe::Usage::Media)
               ->setContentType(oboe::ContentType::Music)
               ->setDataCallback(this)
               ->setErrorCallback(this);
        return builder.openStream(mStream);
    };

    oboe::Result result = oboe::Result::ErrorInternal;
    bool exclusiveAcquired = false;

    if (config.preferExclusive) {
        result = tryOpen(oboe::SharingMode::Exclusive);
        if (result == oboe::Result::OK && mStream) {
            exclusiveAcquired = (mStream->getSharingMode() == oboe::SharingMode::Exclusive);
        }
    }

    if (result != oboe::Result::OK || !mStream) {
        mStream.reset();
        result = tryOpen(oboe::SharingMode::Shared);
        exclusiveAcquired = false;
    }

    if (result != oboe::Result::OK || !mStream) {
        mIsOpen.store(false, std::memory_order_release);
        mIsExclusive.store(false, std::memory_order_release);
        return false;
    }

    const int32_t framesPerBurst = std::max(1, mStream->getFramesPerBurst());
    mStream->setBufferSizeInFrames(framesPerBurst * config.bufferBursts);

    const int32_t actualRate = mStream->getSampleRate();
    const int32_t actualChannels = mStream->getChannelCount();
    mDsp.configure(static_cast<double>(actualRate), static_cast<size_t>(actualChannels));
    mDsp.setBitPerfectBypass(config.bitPerfectBypass);

    mIsExclusive.store(exclusiveAcquired, std::memory_order_release);
    mIsOpen.store(true, std::memory_order_release);
    return true;
}

void OboeAudioEngine::closeStream() {
    mIsPlaying.store(false, std::memory_order_release);
    mIsOpen.store(false, std::memory_order_release);
    if (mStream) {
        mStream->requestStop();
        mStream->close();
        mStream.reset();
    }
    mIsExclusive.store(false, std::memory_order_release);
}

bool OboeAudioEngine::start() {
    if (!mStream) return false;
    const oboe::Result res = mStream->requestStart();
    if (res == oboe::Result::OK) {
        mIsPlaying.store(true, std::memory_order_release);
        return true;
    }
    return false;
}

bool OboeAudioEngine::pause() {
    if (!mStream) return false;
    const oboe::Result res = mStream->requestPause();
    if (res == oboe::Result::OK) {
        mIsPlaying.store(false, std::memory_order_release);
        return true;
    }
    return false;
}

void OboeAudioEngine::stop() {
    mIsPlaying.store(false, std::memory_order_release);
    if (mStream) {
        mStream->requestStop();
    }
    clearBuffers();
}

size_t OboeAudioEngine::pushPcmFloat(const float* interleavedFrames, size_t numFrames) {
    if (!mRingBuffer) return 0;
    return mRingBuffer->writeFrames(interleavedFrames, numFrames);
}

void OboeAudioEngine::clearBuffers() {
    if (mRingBuffer) mRingBuffer->clear();
    if (mCaptureBuffer) mCaptureBuffer->clear();
    mDsp.resetStates();
}

void OboeAudioEngine::setBitPerfectBypass(bool enabled) {
    mConfig.bitPerfectBypass = enabled;
    mDsp.setBitPerfectBypass(enabled);
}

void OboeAudioEngine::setBandGainDb(size_t bandIndex, float gainDb) {
    mDsp.setBandGainDb(bandIndex, gainDb);
}

void OboeAudioEngine::setReplayGainDb(float replayGainDb) {
    mDsp.setReplayGainDb(replayGainDb);
}

void OboeAudioEngine::setVolume(float linearGain) {
    mVolume.store(std::clamp(linearGain, 0.0f, 1.0f), std::memory_order_relaxed);
}

float OboeAudioEngine::getVolume() const {
    return mVolume.load(std::memory_order_relaxed);
}

size_t OboeAudioEngine::getActiveChannelCount() const {
    if (mRingBuffer) {
        return std::max<size_t>(1, mRingBuffer->getChannelCount());
    }
    return static_cast<size_t>(std::max<int32_t>(1, mConfig.channelCount));
}

size_t OboeAudioEngine::copyCaptureSamples(float* outMono, size_t maxSamples) {
    if (!mCaptureBuffer || !outMono || maxSamples == 0) return 0;
    return mCaptureBuffer->readFrames(outMono, maxSamples);
}

OboeTelemetry OboeAudioEngine::getTelemetry() const {
    OboeTelemetry t;
    t.isOpen = mIsOpen.load(std::memory_order_acquire);
    t.isPlaying = mIsPlaying.load(std::memory_order_acquire);
    t.isExclusive = mIsExclusive.load(std::memory_order_acquire);
    t.isBitPerfect = mDsp.isBitPerfectBypass();
    t.framesRendered = mFramesRendered.load(std::memory_order_relaxed);
    t.reconnectCount = mReconnectCount.load(std::memory_order_relaxed);
    if (mRingBuffer) {
        t.ringUnderrunCount = mRingBuffer->getUnderrunCount();
    }
    if (mStream) {
        t.sampleRate = mStream->getSampleRate();
        t.channelCount = mStream->getChannelCount();
        t.framesPerBurst = mStream->getFramesPerBurst();
        t.bufferSizeInFrames = mStream->getBufferSizeInFrames();
        t.xRunCount = mStream->getXRunCount().value();
        if (t.sampleRate > 0) {
            t.estimatedLatencyMs = (1000.0 * static_cast<double>(t.bufferSizeInFrames)) /
                                   static_cast<double>(t.sampleRate);
        }
    }
    return t;
}

oboe::DataCallbackResult OboeAudioEngine::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames
) {
    if (!audioData || numFrames <= 0) {
        return oboe::DataCallbackResult::Continue;
    }

    auto* out = static_cast<float*>(audioData);
    const size_t frames = static_cast<size_t>(numFrames);
    const size_t channels = static_cast<size_t>(
        audioStream ? std::max(1, audioStream->getChannelCount()) : mConfig.channelCount
    );

    if (!mRingBuffer) {
        std::memset(out, 0, frames * channels * sizeof(float));
        return oboe::DataCallbackResult::Continue;
    }

    mRingBuffer->readFrames(out, frames);

    // Apply DSP only when Bit-Perfect bypass is disabled.
    mDsp.process(out, frames);

    // Apply master software volume when not in bit-perfect bypass (or if user attenuates).
    const float vol = mVolume.load(std::memory_order_relaxed);
    if (!mDsp.isBitPerfectBypass() && std::fabs(vol - 1.0f) > 1e-5f) {
        const size_t totalSamples = frames * channels;
        for (size_t i = 0; i < totalSamples; ++i) {
            out[i] *= vol;
        }
    }

    // Feed live spectrogram capture tap with mono downmix (lock-free, no allocation).
    if (mCaptureBuffer) {
        for (size_t f = 0; f < frames; ++f) {
            float mono = 0.0f;
            for (size_t c = 0; c < channels; ++c) {
                mono += out[f * channels + c];
            }
            mono /= static_cast<float>(channels);
            mCaptureBuffer->writeFrames(&mono, 1);
        }
    }

    mFramesRendered.fetch_add(static_cast<int64_t>(frames), std::memory_order_relaxed);
    return oboe::DataCallbackResult::Continue;
}

void OboeAudioEngine::onErrorAfterClose(oboe::AudioStream* /*audioStream*/, oboe::Result error) {
    const bool wasPlaying = mIsPlaying.load(std::memory_order_acquire);
    mIsOpen.store(false, std::memory_order_release);
    mIsPlaying.store(false, std::memory_order_release);

    if (error == oboe::Result::ErrorDisconnected) {
        // Automatic reconnection when USB DAC or headphones are disconnected/changed.
        mStream.reset();
        if (openStreamInternal(mConfig)) {
            mReconnectCount.fetch_add(1, std::memory_order_relaxed);
            if (wasPlaying) {
                start();
            }
        }
    }
}

}  // namespace sonora
