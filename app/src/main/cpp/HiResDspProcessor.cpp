// SPDX-License-Identifier: MIT
#include "HiResDspProcessor.h"

#include <algorithm>
#include <cmath>

namespace sonora {

namespace {
constexpr double kPi = 3.14159265358979323846;
constexpr double kDefaultQ = 1.41421356237;  // ~1 octave width
constexpr float kMinGainDb = -12.0f;
constexpr float kMaxGainDb = 12.0f;
constexpr float kLimiterThreshold = 0.94406088f;  // -0.5 dBFS
}  // namespace

HiResDspProcessor::HiResDspProcessor(double sampleRate, size_t channels)
    : mSampleRate(std::max(8000.0, sampleRate)),
      mChannels(std::clamp<size_t>(channels, 1, 8)) {
    mBandGainsDb.fill(0.0f);
    for (size_t i = 0; i < kBandCount; ++i) {
        updateBandCoeffs(i);
    }
    resetStates();
}

void HiResDspProcessor::configure(double sampleRate, size_t channels) {
    mSampleRate = std::max(8000.0, sampleRate);
    mChannels = std::clamp<size_t>(channels, 1, 8);
    for (size_t i = 0; i < kBandCount; ++i) {
        updateBandCoeffs(i);
    }
    resetStates();
}

void HiResDspProcessor::setBandGainDb(size_t bandIndex, float gainDb) {
    if (bandIndex >= kBandCount) return;
    mBandGainsDb[bandIndex] = std::clamp(gainDb, kMinGainDb, kMaxGainDb);
    updateBandCoeffs(bandIndex);
}

float HiResDspProcessor::getBandGainDb(size_t bandIndex) const {
    if (bandIndex >= kBandCount) return 0.0f;
    return mBandGainsDb[bandIndex];
}

void HiResDspProcessor::setAllBandGainsDb(const std::array<float, kBandCount>& gainsDb) {
    for (size_t i = 0; i < kBandCount; ++i) {
        mBandGainsDb[i] = std::clamp(gainsDb[i], kMinGainDb, kMaxGainDb);
        updateBandCoeffs(i);
    }
}

void HiResDspProcessor::setReplayGainDb(float replayGainDb) {
    const float clamped = std::clamp(replayGainDb, -18.0f, 18.0f);
    mReplayGainDb.store(clamped, std::memory_order_relaxed);
    mReplayGainLinear = std::pow(10.0f, clamped / 20.0f);
}

float HiResDspProcessor::getReplayGainDb() const {
    return mReplayGainDb.load(std::memory_order_relaxed);
}

void HiResDspProcessor::setBitPerfectBypass(bool enabled) {
    mBitPerfectBypass.store(enabled, std::memory_order_release);
}

bool HiResDspProcessor::isBitPerfectBypass() const {
    return mBitPerfectBypass.load(std::memory_order_acquire);
}

void HiResDspProcessor::setLimiterEnabled(bool enabled) {
    mLimiterEnabled.store(enabled, std::memory_order_release);
}

bool HiResDspProcessor::isLimiterEnabled() const {
    return mLimiterEnabled.load(std::memory_order_acquire);
}

void HiResDspProcessor::resetStates() {
    for (auto& band : mStates) {
        for (auto& ch : band) {
            ch.z1 = 0.0;
            ch.z2 = 0.0;
        }
    }
}

void HiResDspProcessor::updateBandCoeffs(size_t bandIndex) {
    const double freq = kBandFrequenciesHz[bandIndex];
    const double nyquist = mSampleRate * 0.5;
    // Bypass bands too close to or above Nyquist to avoid instability.
    if (freq >= nyquist * 0.92 || std::abs(mBandGainsDb[bandIndex]) < 1e-4f) {
        mCoeffs[bandIndex] = BiquadCoeffs{};
        return;
    }

    const double A = std::pow(10.0, static_cast<double>(mBandGainsDb[bandIndex]) / 40.0);
    const double w0 = 2.0 * kPi * freq / mSampleRate;
    const double cosW0 = std::cos(w0);
    const double sinW0 = std::sin(w0);
    const double alpha = sinW0 / (2.0 * kDefaultQ);

    const double b0 = 1.0 + alpha * A;
    const double b1 = -2.0 * cosW0;
    const double b2 = 1.0 - alpha * A;
    const double a0 = 1.0 + alpha / A;
    const double a1 = -2.0 * cosW0;
    const double a2 = 1.0 - alpha / A;

    mCoeffs[bandIndex].b0 = b0 / a0;
    mCoeffs[bandIndex].b1 = b1 / a0;
    mCoeffs[bandIndex].b2 = b2 / a0;
    mCoeffs[bandIndex].a1 = a1 / a0;
    mCoeffs[bandIndex].a2 = a2 / a0;
}

float HiResDspProcessor::softLimitSample(float x) {
    const float absX = std::fabs(x);
    if (absX <= kLimiterThreshold) {
        return x;
    }
    const float sign = (x >= 0.0f) ? 1.0f : -1.0f;
    const float excess = absX - kLimiterThreshold;
    const float headroom = 1.0f - kLimiterThreshold;
    const float compressed = kLimiterThreshold + headroom * std::tanh(excess / headroom);
    return sign * std::min(compressed, 0.9999f);
}

void HiResDspProcessor::process(float* interleavedPcm, size_t numFrames) {
    if (!interleavedPcm || numFrames == 0) return;
    if (mBitPerfectBypass.load(std::memory_order_acquire)) {
        // True bit-perfect pass-through: skip ReplayGain, EQ, and limiter completely.
        return;
    }

    const bool applyLimiter = mLimiterEnabled.load(std::memory_order_acquire);
    const float preamp = mReplayGainLinear;

    for (size_t frame = 0; frame < numFrames; ++frame) {
        for (size_t ch = 0; ch < mChannels; ++ch) {
            const size_t idx = frame * mChannels + ch;
            double sample = static_cast<double>(interleavedPcm[idx] * preamp);

            for (size_t b = 0; b < kBandCount; ++b) {
                const auto& c = mCoeffs[b];
                if (c.b0 == 1.0 && c.b1 == 0.0 && c.b2 == 0.0 && c.a1 == 0.0 && c.a2 == 0.0) {
                    continue;
                }
                auto& s = mStates[b][ch];
                const double out = c.b0 * sample + s.z1;
                s.z1 = c.b1 * sample - c.a1 * out + s.z2;
                s.z2 = c.b2 * sample - c.a2 * out;
                sample = out;
            }

            float outSample = static_cast<float>(sample);
            if (applyLimiter) {
                outSample = softLimitSample(outSample);
            }
            interleavedPcm[idx] = outSample;
        }
    }
}

}  // namespace sonora
