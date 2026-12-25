// SPDX-License-Identifier: MIT
#pragma once

#include <array>
#include <atomic>
#include <cstddef>

namespace sonora {

/**
 * @brief Hi-Res DSP processor featuring a 10-band peaking biquad EQ, ReplayGain preamp,
 * soft limiter at -0.5 dBFS, and a true Bit-Perfect bypass mode.
 */
class HiResDspProcessor {
public:
    static constexpr size_t kBandCount = 10;
    static constexpr std::array<double, kBandCount> kBandFrequenciesHz = {
        31.0, 62.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0
    };

    HiResDspProcessor(double sampleRate = 48000.0, size_t channels = 2);

    void configure(double sampleRate, size_t channels);
    void setBandGainDb(size_t bandIndex, float gainDb);
    float getBandGainDb(size_t bandIndex) const;
    void setAllBandGainsDb(const std::array<float, kBandCount>& gainsDb);

    void setReplayGainDb(float replayGainDb);
    float getReplayGainDb() const;

    void setBitPerfectBypass(bool enabled);
    bool isBitPerfectBypass() const;

    void setLimiterEnabled(bool enabled);
    bool isLimiterEnabled() const;

    void resetStates();

    /**
     * @brief Processes interleaved float32 PCM frames in place.
     * When bit-perfect bypass is enabled, the buffer is left untouched bit-for-bit.
     */
    void process(float* interleavedPcm, size_t numFrames);

private:
    struct BiquadCoeffs {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0;
        double a1 = 0.0, a2 = 0.0;
    };

    struct BiquadState {
        double z1 = 0.0, z2 = 0.0;
    };

    void updateBandCoeffs(size_t bandIndex);
    static float softLimitSample(float x);

    double mSampleRate;
    size_t mChannels;
    std::array<float, kBandCount> mBandGainsDb{};
    std::array<BiquadCoeffs, kBandCount> mCoeffs{};
    std::array<std::array<BiquadState, 8>, kBandCount> mStates{};
    std::atomic<float> mReplayGainDb{0.0f};
    std::atomic<bool> mBitPerfectBypass{false};
    std::atomic<bool> mLimiterEnabled{true};
    float mReplayGainLinear = 1.0f;
};

}  // namespace sonora
