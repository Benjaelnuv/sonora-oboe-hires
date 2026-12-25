// SPDX-License-Identifier: MIT
#pragma once

/**
 * @file oboe_host_stub.h
 * @brief Lightweight host-side stub of the Google Oboe C++ API used exclusively when
 *        OBOE_HOST_TEST is defined so native DSP and stream lifecycle logic can be
 *        unit-tested via CMake/CTest on Linux without Android NDK.
 */

#include <algorithm>
#include <cstdint>
#include <memory>

namespace oboe {

enum class Result {
    OK = 0,
    ErrorInternal = -899,
    ErrorDisconnected = -898,
    ErrorUnavailable = -897
};

enum class Direction { Output, Input };
enum class PerformanceMode { None, PowerSaving, LowLatency };
enum class SharingMode { Exclusive, Shared };
enum class AudioFormat { Invalid, I16, Float, I24, I32 };
enum class SampleRateConversionQuality { None, Fastest, Low, Medium, High, Best };
enum class Usage { Media, VoiceCommunication, Game };
enum class ContentType { Music, Speech, Movie };
enum class DataCallbackResult { Continue, Stop };

template <typename T>
struct ResultWithValue {
    explicit ResultWithValue(T val, Result res = Result::OK) : mValue(val), mError(res) {}
    T value() const { return mValue; }
    Result error() const { return mError; }
    explicit operator bool() const { return mError == Result::OK; }
private:
    T mValue;
    Result mError;
};

class AudioStream;

class AudioStreamDataCallback {
public:
    virtual ~AudioStreamDataCallback() = default;
    virtual DataCallbackResult onAudioReady(AudioStream* audioStream, void* audioData, int32_t numFrames) = 0;
};

class AudioStreamErrorCallback {
public:
    virtual ~AudioStreamErrorCallback() = default;
    virtual void onErrorAfterClose(AudioStream* /*audioStream*/, Result /*error*/) {}
};

class AudioStream {
public:
    AudioStream(
        int32_t sampleRate,
        int32_t channelCount,
        SharingMode sharingMode,
        AudioFormat format,
        int32_t framesPerBurst,
        AudioStreamDataCallback* dataCb,
        AudioStreamErrorCallback* errorCb
    ) : mSampleRate(sampleRate),
        mChannelCount(channelCount),
        mSharingMode(sharingMode),
        mFormat(format),
        mFramesPerBurst(framesPerBurst),
        mBufferSizeInFrames(framesPerBurst * 2),
        mDataCallback(dataCb),
        mErrorCallback(errorCb) {}

    virtual ~AudioStream() = default;

    Result requestStart() { mStarted = true; return Result::OK; }
    Result requestPause() { mStarted = false; return Result::OK; }
    Result requestStop() { mStarted = false; return Result::OK; }
    Result close() { mClosed = true; mStarted = false; return Result::OK; }

    int32_t getSampleRate() const { return mSampleRate; }
    int32_t getChannelCount() const { return mChannelCount; }
    SharingMode getSharingMode() const { return mSharingMode; }
    AudioFormat getFormat() const { return mFormat; }
    int32_t getFramesPerBurst() const { return mFramesPerBurst; }
    int32_t getBufferSizeInFrames() const { return mBufferSizeInFrames; }
    ResultWithValue<int32_t> setBufferSizeInFrames(int32_t requestedFrames) {
        mBufferSizeInFrames = std::max(mFramesPerBurst, requestedFrames);
        return ResultWithValue<int32_t>(mBufferSizeInFrames);
    }
    ResultWithValue<int32_t> getXRunCount() const { return ResultWithValue<int32_t>(mXRunCount); }

    bool isStarted() const { return mStarted; }
    bool isClosed() const { return mClosed; }

    // Test hooks
    void setXRunCountForTest(int32_t count) { mXRunCount = count; }
    DataCallbackResult pumpCallbackForTest(void* audioData, int32_t numFrames) {
        if (!mDataCallback) return DataCallbackResult::Stop;
        return mDataCallback->onAudioReady(this, audioData, numFrames);
    }
    void triggerDisconnectForTest() {
        mStarted = false;
        mClosed = true;
        if (mErrorCallback) {
            mErrorCallback->onErrorAfterClose(this, Result::ErrorDisconnected);
        }
    }

private:
    int32_t mSampleRate;
    int32_t mChannelCount;
    SharingMode mSharingMode;
    AudioFormat mFormat;
    int32_t mFramesPerBurst;
    int32_t mBufferSizeInFrames;
    int32_t mXRunCount = 0;
    bool mStarted = false;
    bool mClosed = false;
    AudioStreamDataCallback* mDataCallback;
    AudioStreamErrorCallback* mErrorCallback;
};

struct HostStubConfig {
    static inline bool rejectExclusiveMode = false;
    static inline int32_t simulatedFramesPerBurst = 256;
    static inline int32_t maxSampleRate = 384000;
};

class AudioStreamBuilder {
public:
    AudioStreamBuilder* setDirection(Direction d) { mDirection = d; return this; }
    AudioStreamBuilder* setPerformanceMode(PerformanceMode p) { mPerfMode = p; return this; }
    AudioStreamBuilder* setSharingMode(SharingMode s) { mSharingMode = s; return this; }
    AudioStreamBuilder* setFormat(AudioFormat f) { mFormat = f; return this; }
    AudioStreamBuilder* setChannelCount(int32_t c) { mChannelCount = c; return this; }
    AudioStreamBuilder* setSampleRate(int32_t r) { mSampleRate = r; return this; }
    AudioStreamBuilder* setSampleRateConversionQuality(SampleRateConversionQuality q) { mSrcQ = q; return this; }
    AudioStreamBuilder* setUsage(Usage u) { mUsage = u; return this; }
    AudioStreamBuilder* setContentType(ContentType t) { mContentType = t; return this; }
    AudioStreamBuilder* setDataCallback(AudioStreamDataCallback* cb) { mDataCb = cb; return this; }
    AudioStreamBuilder* setErrorCallback(AudioStreamErrorCallback* cb) { mErrorCb = cb; return this; }

    Result openStream(std::shared_ptr<AudioStream>& stream) {
        if (mSharingMode == SharingMode::Exclusive && HostStubConfig::rejectExclusiveMode) {
            return Result::ErrorUnavailable;
        }
        const int32_t rate = std::min(mSampleRate, HostStubConfig::simulatedFramesPerBurst > 0 ? HostStubConfig::maxSampleRate : mSampleRate);
        stream = std::make_shared<AudioStream>(
            rate, mChannelCount, mSharingMode, mFormat,
            HostStubConfig::simulatedFramesPerBurst, mDataCb, mErrorCb
        );
        return Result::OK;
    }

private:
    Direction mDirection = Direction::Output;
    PerformanceMode mPerfMode = PerformanceMode::None;
    SharingMode mSharingMode = SharingMode::Shared;
    AudioFormat mFormat = AudioFormat::Float;
    int32_t mChannelCount = 2;
    int32_t mSampleRate = 48000;
    SampleRateConversionQuality mSrcQ = SampleRateConversionQuality::None;
    Usage mUsage = Usage::Media;
    ContentType mContentType = ContentType::Music;
    AudioStreamDataCallback* mDataCb = nullptr;
    AudioStreamErrorCallback* mErrorCb = nullptr;
};

}  // namespace oboe
