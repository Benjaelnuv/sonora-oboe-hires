// SPDX-License-Identifier: MIT
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

#include "OboeAudioEngine.h"
#include "SpectrogramAnalyzer.h"

namespace {

constexpr double kPi = 3.14159265358979323846;
int gPassed = 0;
int gFailed = 0;

void check(bool condition, const char* name, const char* detail = "") {
    if (condition) {
        ++gPassed;
        std::printf("  [PASS] %s\n", name);
    } else {
        ++gFailed;
        std::printf("  [FAIL] %s %s\n", name, detail);
    }
}

std::vector<float> makeBandLimitedNoise(size_t samples, int sampleRate, double cutoffHz) {
    // Additive cosine bank from 200 Hz up to cutoffHz (deterministic, flat spectrum)
    std::vector<float> out(samples, 0.0f);
    const double stepHz = 250.0;
    const int numTones = std::max(1, static_cast<int>((cutoffHz - 200.0) / stepHz));
    const double amp = 0.7 / std::sqrt(static_cast<double>(numTones));
    for (int t = 0; t < numTones; ++t) {
        const double freq = 200.0 + t * stepHz;
        const double phase = static_cast<double>(t) * 1.13;
        for (size_t i = 0; i < samples; ++i) {
            out[i] += static_cast<float>(amp * std::sin(2.0 * kPi * freq * i / sampleRate + phase));
        }
    }
    return out;
}

void testExclusiveAndSharedFallback() {
    oboe::HostStubConfig::rejectExclusiveMode = false;
    oboe::HostStubConfig::simulatedFramesPerBurst = 192;

    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 96000;
    cfg.channelCount = 2;
    cfg.preferExclusive = true;
    cfg.bufferBursts = 2;

    check(engine.openStream(cfg), "Open Exclusive 96kHz stream");
    auto t = engine.getTelemetry();
    check(t.isOpen && t.isExclusive && t.sampleRate == 96000 && t.bufferSizeInFrames == 384,
          "Exclusive telemetry matches 96kHz 2x burst");

    // Fallback to Shared when Exclusive is rejected
    oboe::HostStubConfig::rejectExclusiveMode = true;
    check(engine.openStream(cfg), "Open Shared fallback stream when Exclusive rejected");
    auto t2 = engine.getTelemetry();
    check(t2.isOpen && !t2.isExclusive && t2.sampleRate == 96000,
          "Telemetry reports Shared fallback");
    oboe::HostStubConfig::rejectExclusiveMode = false;
}

void testBitPerfectVsEqAndXRun() {
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 192000;
    cfg.channelCount = 2;
    cfg.bitPerfectBypass = true;
    const bool opened = engine.openStream(cfg);
    const bool started = engine.start();
    check(opened && started, "Open and start 192kHz stream");
    if (!opened || !started || !engine.getStreamForTest()) return;

    std::vector<float> input(256 * 2);
    for (size_t i = 0; i < 256; ++i) {
        const float v = static_cast<float>(0.35 * std::sin(2.0 * kPi * 1000.0 * i / 192000.0));
        input[i * 2] = v;
        input[i * 2 + 1] = -v;
    }
    engine.setBandGainDb(5, 12.0f);  // +12 dB at 1 kHz (must be ignored in Bit-Perfect)
    engine.setReplayGainDb(-6.0f);   // Must also be ignored in Bit-Perfect
    engine.setVolume(0.2f);          // Must also be ignored in Bit-Perfect
    engine.pushPcmFloat(input.data(), 256);

    std::vector<float> out(256 * 2, 0.0f);
    engine.getStreamForTest()->pumpCallbackForTest(out.data(), 256);
    float maxDiff = 0.0f;
    for (size_t i = 0; i < out.size(); ++i) {
        maxDiff = std::max(maxDiff, std::fabs(out[i] - input[i]));
    }
    check(maxDiff < 1e-6f, "Bit-Perfect bypass leaves 192kHz PCM untouched");

    // Disable Bit-Perfect and verify EQ alters output
    engine.setBitPerfectBypass(false);
    engine.setVolume(1.0f);
    engine.setReplayGainDb(0.0f);
    engine.pushPcmFloat(input.data(), 256);
    std::vector<float> eqOut(256 * 2, 0.0f);
    engine.getStreamForTest()->pumpCallbackForTest(eqOut.data(), 256);
    float maxEqDiff = 0.0f;
    for (size_t i = 0; i < eqOut.size(); ++i) {
        maxEqDiff = std::max(maxEqDiff, std::fabs(eqOut[i] - input[i]));
    }
    check(maxEqDiff > 0.05f, "10-band EQ +12dB at 1kHz modifies signal when bypass disabled");

    // Verify live capture tap received mono samples before clearing buffers
    std::vector<float> tap(256, 0.0f);
    size_t tapCount = engine.copyCaptureSamples(tap.data(), tap.size());
    check(tapCount == 256, "Capture tap collects mono samples for live spectrogram");

    // Clear buffers/DSP filter state, trigger underrun (ring buffer empty), verify silence + underrun count
    engine.clearBuffers();
    std::vector<float> underrunOut(128 * 2, 1.0f);
    engine.getStreamForTest()->pumpCallbackForTest(underrunOut.data(), 128);
    bool allZero = true;
    for (float s : underrunOut) if (std::fabs(s) > 1e-6f) allZero = false;
    check(allZero && engine.getTelemetry().ringUnderrunCount >= 1,
          "Underrun fills silence and increments ringUnderrunCount");
}

void testUsbDacDisconnectRecovery() {
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 96000;
    cfg.channelCount = 2;
    const bool opened = engine.openStream(cfg);
    const bool started = engine.start();
    check(opened && started, "Open and start 96kHz stream for disconnect test");
    if (!opened || !started || !engine.getStreamForTest()) return;

    engine.getStreamForTest()->triggerDisconnectForTest();
    auto t = engine.getTelemetry();
    check(t.isOpen && t.isPlaying && t.reconnectCount == 1,
          "Automatic reconnection restores stream and playback after ErrorDisconnected");
}

void testFftCutoffs() {
    const int sr96 = 96000;
    auto sig16 = makeBandLimitedNoise(16384, sr96, 16000.0);
    auto spec16 = sonora::SpectrogramAnalyzer::computeSpectrogram(sig16.data(), sig16.size(), sr96, 4096, 1024);
    double cut16 = sonora::SpectrogramAnalyzer::estimateCutoffFrequencyHz(spec16.averageSpectrumDb, sr96);
    check(cut16 >= 15200.0 && cut16 <= 17000.0, "FFT detects ~16kHz cutoff");

    auto sig20 = makeBandLimitedNoise(16384, sr96, 20000.0);
    auto spec20 = sonora::SpectrogramAnalyzer::computeSpectrogram(sig20.data(), sig20.size(), sr96, 4096, 1024);
    double cut20 = sonora::SpectrogramAnalyzer::estimateCutoffFrequencyHz(spec20.averageSpectrumDb, sr96);
    check(cut20 >= 19200.0 && cut20 <= 21000.0, "FFT detects ~20kHz cutoff");

    auto sig22 = makeBandLimitedNoise(16384, sr96, 22000.0);
    auto spec22 = sonora::SpectrogramAnalyzer::computeSpectrogram(sig22.data(), sig22.size(), sr96, 4096, 1024);
    double cut22 = sonora::SpectrogramAnalyzer::estimateCutoffFrequencyHz(spec22.averageSpectrumDb, sr96);
    check(cut22 >= 21200.0 && cut22 <= 23000.0, "FFT detects ~22kHz cutoff");

    auto sig40 = makeBandLimitedNoise(16384, sr96, 40000.0);
    auto spec40 = sonora::SpectrogramAnalyzer::computeSpectrogram(sig40.data(), sig40.size(), sr96, 4096, 1024);
    double cut40 = sonora::SpectrogramAnalyzer::estimateCutoffFrequencyHz(spec40.averageSpectrumDb, sr96);
    double ultra = sonora::SpectrogramAnalyzer::computeUltrasonicEnergyRatioDb(spec40.averageSpectrumDb, sr96);
    check(cut40 >= 38500.0 && ultra > -20.0, "FFT detects ~40kHz Hi-Res content and ultrasonic energy");

    double corrSelf = sonora::SpectrogramAnalyzer::computePearsonCorrelation(
        spec20.averageSpectrumDb, spec20.averageSpectrumDb, sr96, 200.0, 16000.0
    );
    check(corrSelf > 0.999, "Pearson correlation of identical spectra is ~1.0");
}

void testActiveChannelCount() {
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 48000;

    cfg.channelCount = 1;
    check(engine.openStream(cfg) && engine.getActiveChannelCount() == 1,
          "getActiveChannelCount reports mono (1) stream");

    cfg.channelCount = 2;
    check(engine.openStream(cfg) && engine.getActiveChannelCount() == 2,
          "getActiveChannelCount reports stereo (2) stream");

    cfg.channelCount = 6;
    check(engine.openStream(cfg) && engine.getActiveChannelCount() == 6,
          "getActiveChannelCount reports multichannel (6) stream");
}

}  // namespace

int main() {
    std::printf("Running C++17 OboeEngineBaseTests...\n");
    testExclusiveAndSharedFallback();
    testBitPerfectVsEqAndXRun();
    testUsbDacDisconnectRecovery();
    testActiveChannelCount();
    testFftCutoffs();
    std::printf("TOTAL C++ OboeEngineBaseTests: passed=%d, failed=%d\n", gPassed, gFailed);
    return (gFailed == 0) ? 0 : 1;
}
