// SPDX-License-Identifier: MIT
#pragma once

#include <complex>
#include <cstddef>
#include <vector>

namespace sonora {

enum class WindowType {
    Hann,
    BlackmanHarris
};

struct SpectrogramResult {
    int sampleRate = 48000;
    int fftSize = 2048;
    int hopSize = 512;
    int frameCount = 0;
    int binCount = 0;
    /** Row-major STFT magnitude matrix in dBFS [-120, 0] of size frameCount * binCount. */
    std::vector<float> magnitudesDb;
    /** Average magnitude spectrum per frequency bin in dBFS [-120, 0]. */
    std::vector<float> averageSpectrumDb;
};

/**
 * @brief Pure C++17 Radix-2 FFT & STFT analyzer for authenticity verification and YouTube Music comparison.
 */
class SpectrogramAnalyzer {
public:
    static constexpr float kFloorDb = -120.0f;

    static bool isPowerOfTwo(size_t n);

    static std::vector<float> buildWindow(size_t size, WindowType type);

    static void fftInPlace(std::vector<std::complex<double>>& buffer);

    /**
     * @brief Computes normalized STFT spectrogram (2.0 / windowSum) so a unit sine wave maps near 0 dBFS.
     */
    static SpectrogramResult computeSpectrogram(
        const float* monoSamples,
        size_t sampleCount,
        int sampleRate,
        int fftSize = 2048,
        int hopSize = 512,
        WindowType windowType = WindowType::Hann
    );

    /**
     * @brief Estimates the effective upper frequency cutoff in Hz where spectrum drops below reference threshold.
     */
    static double estimateCutoffFrequencyHz(
        const std::vector<float>& avgSpectrumDb,
        int sampleRate,
        double thresholdDropDb = 60.0
    );

    /**
     * @brief Measures spectral shelf steepness around cutoff frequency (dB drop per kHz).
     */
    static double computeShelfSharpnessDbPerKhz(
        const std::vector<float>& avgSpectrumDb,
        int sampleRate,
        double cutoffHz
    );

    /**
     * @brief Computes average energy above 20 kHz relative to mid-band (1 kHz - 10 kHz).
     */
    static double computeUltrasonicEnergyRatioDb(
        const std::vector<float>& avgSpectrumDb,
        int sampleRate
    );

    /**
     * @brief Computes Pearson correlation between two average spectra within [minFreqHz, maxFreqHz].
     */
    static double computePearsonCorrelation(
        const std::vector<float>& spectrumA,
        const std::vector<float>& spectrumB,
        int sampleRate,
        double minFreqHz = 200.0,
        double maxFreqHz = 16000.0
    );
};

}  // namespace sonora
