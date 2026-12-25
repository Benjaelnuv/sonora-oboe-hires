// SPDX-License-Identifier: MIT
#include "SpectrogramAnalyzer.h"

#include <algorithm>
#include <cmath>
#include <numeric>

namespace sonora {

namespace {
constexpr double kPi = 3.14159265358979323846;
}

bool SpectrogramAnalyzer::isPowerOfTwo(size_t n) {
    return n >= 2 && (n & (n - 1)) == 0;
}

std::vector<float> SpectrogramAnalyzer::buildWindow(size_t size, WindowType type) {
    std::vector<float> window(size, 1.0f);
    if (size <= 1) return window;
    const double denom = static_cast<double>(size - 1);
    for (size_t i = 0; i < size; ++i) {
        const double x = static_cast<double>(i) / denom;
        if (type == WindowType::Hann) {
            window[i] = static_cast<float>(0.5 * (1.0 - std::cos(2.0 * kPi * x)));
        } else {
            const double a0 = 0.35875;
            const double a1 = 0.48829;
            const double a2 = 0.14128;
            const double a3 = 0.01168;
            window[i] = static_cast<float>(
                a0 - a1 * std::cos(2.0 * kPi * x)
                   + a2 * std::cos(4.0 * kPi * x)
                   - a3 * std::cos(6.0 * kPi * x)
            );
        }
    }
    return window;
}

void SpectrogramAnalyzer::fftInPlace(std::vector<std::complex<double>>& buffer) {
    const size_t n = buffer.size();
    if (!isPowerOfTwo(n)) return;

    // Bit-reversal permutation
    size_t j = 0;
    for (size_t i = 1; i < n; ++i) {
        size_t bit = n >> 1;
        while (j & bit) {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if (i < j) {
            std::swap(buffer[i], buffer[j]);
        }
    }

    // Iterative Cooley-Tukey butterflies
    for (size_t len = 2; len <= n; len <<= 1) {
        const double angle = -2.0 * kPi / static_cast<double>(len);
        const std::complex<double> wLen(std::cos(angle), std::sin(angle));
        const size_t half = len >> 1;
        for (size_t i = 0; i < n; i += len) {
            std::complex<double> w(1.0, 0.0);
            for (size_t k = 0; k < half; ++k) {
                const std::complex<double> u = buffer[i + k];
                const std::complex<double> v = buffer[i + k + half] * w;
                buffer[i + k] = u + v;
                buffer[i + k + half] = u - v;
                w *= wLen;
            }
        }
    }
}

SpectrogramResult SpectrogramAnalyzer::computeSpectrogram(
    const float* monoSamples,
    size_t sampleCount,
    int sampleRate,
    int fftSize,
    int hopSize,
    WindowType windowType
) {
    SpectrogramResult res;
    res.sampleRate = std::max(8000, sampleRate);
    if (!isPowerOfTwo(static_cast<size_t>(fftSize)) || fftSize < 64) {
        fftSize = 2048;
    }
    res.fftSize = fftSize;
    res.hopSize = std::max(1, hopSize);
    res.binCount = fftSize / 2 + 1;

    if (!monoSamples || sampleCount == 0) {
        res.averageSpectrumDb.assign(static_cast<size_t>(res.binCount), kFloorDb);
        return res;
    }

    const size_t n = static_cast<size_t>(fftSize);
    const size_t hop = static_cast<size_t>(res.hopSize);
    const auto window = buildWindow(n, windowType);
    double windowSum = 0.0;
    for (float w : window) windowSum += static_cast<double>(w);
    const double norm = (windowSum > 0.0) ? (2.0 / windowSum) : (2.0 / static_cast<double>(n));

    size_t frameCount = 1;
    if (sampleCount > n) {
        frameCount = 1 + (sampleCount - n) / hop;
    }
    res.frameCount = static_cast<int>(frameCount);
    res.magnitudesDb.assign(frameCount * static_cast<size_t>(res.binCount), kFloorDb);

    std::vector<double> powerSum(static_cast<size_t>(res.binCount), 0.0);
    std::vector<std::complex<double>> fftBuf(n);

    for (size_t f = 0; f < frameCount; ++f) {
        const size_t offset = f * hop;
        for (size_t i = 0; i < n; ++i) {
            const double s = (offset + i < sampleCount) ? static_cast<double>(monoSamples[offset + i]) : 0.0;
            fftBuf[i] = std::complex<double>(s * static_cast<double>(window[i]), 0.0);
        }
        fftInPlace(fftBuf);

        for (size_t b = 0; b < static_cast<size_t>(res.binCount); ++b) {
            const double scale = (b == 0 || b == n / 2) ? (norm * 0.5) : norm;
            const double mag = std::abs(fftBuf[b]) * scale;
            const double magDb = (mag > 1e-6)
                ? std::max<double>(kFloorDb, std::min<double>(0.0, 20.0 * std::log10(mag)))
                : static_cast<double>(kFloorDb);
            res.magnitudesDb[f * static_cast<size_t>(res.binCount) + b] = static_cast<float>(magDb);
            powerSum[b] += mag * mag;
        }
    }

    res.averageSpectrumDb.resize(static_cast<size_t>(res.binCount), kFloorDb);
    for (size_t b = 0; b < static_cast<size_t>(res.binCount); ++b) {
        const double rms = std::sqrt(powerSum[b] / static_cast<double>(frameCount));
        const double db = (rms > 1e-6)
            ? std::max<double>(kFloorDb, std::min<double>(0.0, 20.0 * std::log10(rms)))
            : static_cast<double>(kFloorDb);
        res.averageSpectrumDb[b] = static_cast<float>(db);
    }

    return res;
}

double SpectrogramAnalyzer::estimateCutoffFrequencyHz(
    const std::vector<float>& avgSpectrumDb,
    int sampleRate,
    double thresholdDropDb
) {
    if (avgSpectrumDb.size() < 4 || sampleRate <= 0) return 0.0;
    const size_t binCount = avgSpectrumDb.size();
    const double nyquist = sampleRate * 0.5;
    const double hzPerBin = nyquist / static_cast<double>(binCount - 1);

    // Measure reference level from active bins within 1 kHz .. 12 kHz
    const size_t lowBin = std::min(binCount - 1, static_cast<size_t>(1000.0 / hzPerBin));
    const size_t highBin = std::min(binCount - 1, static_cast<size_t>(std::min(12000.0, nyquist * 0.9) / hzPerBin));

    std::vector<float> activeBins;
    for (size_t b = lowBin; b <= highBin; ++b) {
        if (avgSpectrumDb[b] > -95.0f) {
            activeBins.push_back(avgSpectrumDb[b]);
        }
    }
    double refDb = -20.0;
    if (!activeBins.empty()) {
        std::sort(activeBins.begin(), activeBins.end());
        refDb = static_cast<double>(activeBins[activeBins.size() * 3 / 4]);
    } else {
        refDb = static_cast<double>(*std::max_element(avgSpectrumDb.begin(), avgSpectrumDb.end()));
    }
    if (refDb <= -100.0) return 0.0;

    const double threshold = std::max(kFloorDb + 8.0, refDb - thresholdDropDb);
    // Find highest bin above threshold requiring a small cluster or strong lone peak
    for (size_t b = binCount - 1; b >= 1; --b) {
        if (avgSpectrumDb[b] >= threshold) {
            return static_cast<double>(b) * hzPerBin;
        }
    }
    return 0.0;
}

double SpectrogramAnalyzer::computeShelfSharpnessDbPerKhz(
    const std::vector<float>& avgSpectrumDb,
    int sampleRate,
    double cutoffHz
) {
    if (avgSpectrumDb.size() < 4 || sampleRate <= 0 || cutoffHz <= 1000.0) return 0.0;
    const size_t binCount = avgSpectrumDb.size();
    const double nyquist = sampleRate * 0.5;
    const double hzPerBin = nyquist / static_cast<double>(binCount - 1);

    auto meanDbInRange = [&](double fMin, double fMax) -> double {
        const size_t b0 = std::min(binCount - 1, static_cast<size_t>(std::max(0.0, fMin) / hzPerBin));
        const size_t b1 = std::min(binCount - 1, static_cast<size_t>(std::min(nyquist, fMax) / hzPerBin));
        if (b1 < b0) return kFloorDb;
        double sum = 0.0;
        for (size_t b = b0; b <= b1; ++b) sum += static_cast<double>(avgSpectrumDb[b]);
        return sum / static_cast<double>(b1 - b0 + 1);
    };

    const double belowDb = meanDbInRange(cutoffHz - 1000.0, cutoffHz - 150.0);
    const double aboveDb = meanDbInRange(cutoffHz + 150.0, cutoffHz + 1150.0);
    return std::max(0.0, belowDb - aboveDb);
}

double SpectrogramAnalyzer::computeUltrasonicEnergyRatioDb(
    const std::vector<float>& avgSpectrumDb,
    int sampleRate
) {
    if (avgSpectrumDb.size() < 4 || sampleRate <= 40000) return -120.0;
    const size_t binCount = avgSpectrumDb.size();
    const double nyquist = sampleRate * 0.5;
    const double hzPerBin = nyquist / static_cast<double>(binCount - 1);

    auto bandMeanDb = [&](double fMin, double fMax) -> double {
        const size_t b0 = std::min(binCount - 1, static_cast<size_t>(fMin / hzPerBin));
        const size_t b1 = std::min(binCount - 1, static_cast<size_t>(std::min(nyquist, fMax) / hzPerBin));
        if (b1 <= b0) return kFloorDb;
        double sum = 0.0;
        for (size_t b = b0; b <= b1; ++b) sum += static_cast<double>(avgSpectrumDb[b]);
        return sum / static_cast<double>(b1 - b0 + 1);
    };

    const double midBand = bandMeanDb(1000.0, 10000.0);
    const double ultraBand = bandMeanDb(20500.0, std::min(40000.0, nyquist * 0.98));
    return ultraBand - midBand;
}

double SpectrogramAnalyzer::computePearsonCorrelation(
    const std::vector<float>& spectrumA,
    const std::vector<float>& spectrumB,
    int sampleRate,
    double minFreqHz,
    double maxFreqHz
) {
    const size_t binCount = std::min(spectrumA.size(), spectrumB.size());
    if (binCount < 4 || sampleRate <= 0) return 0.0;
    const double nyquist = sampleRate * 0.5;
    const double hzPerBin = nyquist / static_cast<double>(binCount - 1);

    const size_t b0 = std::min(binCount - 1, static_cast<size_t>(std::max(0.0, minFreqHz) / hzPerBin));
    const size_t b1 = std::min(binCount - 1, static_cast<size_t>(std::min(nyquist, maxFreqHz) / hzPerBin));
    if (b1 <= b0) return 0.0;

    const double n = static_cast<double>(b1 - b0 + 1);
    double sumA = 0.0, sumB = 0.0;
    for (size_t b = b0; b <= b1; ++b) {
        sumA += static_cast<double>(spectrumA[b]);
        sumB += static_cast<double>(spectrumB[b]);
    }
    const double meanA = sumA / n;
    const double meanB = sumB / n;

    double num = 0.0, denA = 0.0, denB = 0.0;
    for (size_t b = b0; b <= b1; ++b) {
        const double da = static_cast<double>(spectrumA[b]) - meanA;
        const double db = static_cast<double>(spectrumB[b]) - meanB;
        num += da * db;
        denA += da * da;
        denB += db * db;
    }
    const double denom = std::sqrt(denA * denB);
    if (denom < 1e-12) return 0.0;
    return std::clamp(num / denom, -1.0, 1.0);
}

}  // namespace sonora
