// SPDX-License-Identifier: MIT
#pragma once

#include <atomic>
#include <algorithm>
#include <cstddef>
#include <cstring>
#include <vector>

namespace sonora {

/**
 * @brief Lock-free Single-Producer Single-Consumer (SPSC) ring buffer for interleaved float32 PCM frames.
 *
 * Guarantees zero heap allocations during real-time audio callbacks (onAudioReady).
 */
class LockFreeRingBuffer {
public:
    /**
     * @param capacityFrames Maximum number of audio frames buffered.
     * @param channelCount Number of interleaved channels per frame (e.g., 2 for stereo).
     */
    LockFreeRingBuffer(size_t capacityFrames, size_t channelCount)
        : mChannels(std::max<size_t>(1, channelCount)),
          mCapacitySamples((std::max<size_t>(16, capacityFrames) + 1) * std::max<size_t>(1, channelCount)),
          mBuffer(mCapacitySamples, 0.0f),
          mReadIndex(0),
          mWriteIndex(0),
          mUnderrunCount(0),
          mDroppedFrames(0) {}

    size_t getChannelCount() const { return mChannels; }
    size_t getCapacityFrames() const { return (mCapacitySamples / mChannels) - 1; }

    size_t getAvailableReadFrames() const {
        const size_t readIdx = mReadIndex.load(std::memory_order_acquire);
        const size_t writeIdx = mWriteIndex.load(std::memory_order_acquire);
        const size_t samples = (writeIdx >= readIdx)
            ? (writeIdx - readIdx)
            : (mCapacitySamples - readIdx + writeIdx);
        return samples / mChannels;
    }

    size_t getAvailableWriteFrames() const {
        const size_t capacity = getCapacityFrames();
        const size_t used = getAvailableReadFrames();
        return (capacity > used) ? (capacity - used) : 0;
    }

    /**
     * @brief Producer method: writes interleaved float32 frames into the ring buffer.
     * @return Number of frames actually written.
     */
    size_t writeFrames(const float* src, size_t numFrames) {
        if (!src || numFrames == 0) return 0;
        const size_t available = getAvailableWriteFrames();
        const size_t framesToWrite = std::min(numFrames, available);
        if (framesToWrite < numFrames) {
            mDroppedFrames.fetch_add(static_cast<uint64_t>(numFrames - framesToWrite),
                                     std::memory_order_relaxed);
        }
        const size_t samplesToWrite = framesToWrite * mChannels;
        const size_t writeIdx = mWriteIndex.load(std::memory_order_relaxed);

        const size_t firstPart = std::min(samplesToWrite, mCapacitySamples - writeIdx);
        std::memcpy(&mBuffer[writeIdx], src, firstPart * sizeof(float));
        const size_t secondPart = samplesToWrite - firstPart;
        if (secondPart > 0) {
            std::memcpy(&mBuffer[0], src + firstPart, secondPart * sizeof(float));
        }

        const size_t nextWrite = (writeIdx + samplesToWrite) % mCapacitySamples;
        mWriteIndex.store(nextWrite, std::memory_order_release);
        return framesToWrite;
    }

    /**
     * @brief Real-time consumer method: reads interleaved float32 frames (zero allocations).
     * Fills remaining frames with silence and increments underrun count when starved.
     * @return Number of frames read from buffered audio (excluding silence padding).
     */
    size_t readFrames(float* dst, size_t numFrames) {
        if (!dst || numFrames == 0) return 0;
        const size_t available = getAvailableReadFrames();
        const size_t framesToRead = std::min(numFrames, available);
        const size_t samplesToRead = framesToRead * mChannels;
        const size_t readIdx = mReadIndex.load(std::memory_order_relaxed);

        const size_t firstPart = std::min(samplesToRead, mCapacitySamples - readIdx);
        if (firstPart > 0) {
            std::memcpy(dst, &mBuffer[readIdx], firstPart * sizeof(float));
        }
        const size_t secondPart = samplesToRead - firstPart;
        if (secondPart > 0) {
            std::memcpy(dst + firstPart, &mBuffer[0], secondPart * sizeof(float));
        }

        const size_t nextRead = (readIdx + samplesToRead) % mCapacitySamples;
        mReadIndex.store(nextRead, std::memory_order_release);

        if (framesToRead < numFrames) {
            const size_t missingSamples = (numFrames - framesToRead) * mChannels;
            std::memset(dst + samplesToRead, 0, missingSamples * sizeof(float));
            mUnderrunCount.fetch_add(1, std::memory_order_relaxed);
        }
        return framesToRead;
    }

    void clear() {
        mReadIndex.store(0, std::memory_order_release);
        mWriteIndex.store(0, std::memory_order_release);
    }

    uint64_t getUnderrunCount() const {
        return mUnderrunCount.load(std::memory_order_relaxed);
    }

    uint64_t getDroppedFrames() const {
        return mDroppedFrames.load(std::memory_order_relaxed);
    }

    void resetCounters() {
        mUnderrunCount.store(0, std::memory_order_relaxed);
        mDroppedFrames.store(0, std::memory_order_relaxed);
    }

private:
    size_t mChannels;
    size_t mCapacitySamples;
    std::vector<float> mBuffer;
    std::atomic<size_t> mReadIndex;
    std::atomic<size_t> mWriteIndex;
    std::atomic<uint64_t> mUnderrunCount;
    std::atomic<uint64_t> mDroppedFrames;
};

}  // namespace sonora
