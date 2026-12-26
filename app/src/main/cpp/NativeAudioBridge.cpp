// SPDX-License-Identifier: MIT
#ifndef OBOE_HOST_TEST

#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <exception>
#include <vector>

#include "OboeAudioEngine.h"
#include "SpectrogramAnalyzer.h"

namespace {
constexpr jint kMaxPushFrames = 65536;
constexpr jint kMaxCaptureSamples = 65536;

// Thread-safe Meyers singleton (C++11 guaranteed initialization).
sonora::OboeAudioEngine& ensureEngine() {
    static sonora::OboeAudioEngine engine;
    return engine;
}

void throwJavaException(JNIEnv* env, const char* className, const char* message) {
    if (!env || env->ExceptionCheck()) return;
    jclass exClass = env->FindClass(className);
    if (exClass != nullptr) {
        env->ThrowNew(exClass, message);
        env->DeleteLocalRef(exClass);
    }
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeOpenStream(
    JNIEnv* env,
    jobject /*thiz*/,
    jint sampleRate,
    jint channelCount,
    jint bitDepth,
    jboolean preferExclusive,
    jboolean bitPerfectBypass
) {
    try {
        sonora::HiResStreamConfig cfg;
        cfg.sampleRate = sampleRate;
        cfg.channelCount = channelCount;
        cfg.bitDepth = bitDepth;
        cfg.preferExclusive = (preferExclusive == JNI_TRUE);
        cfg.bitPerfectBypass = (bitPerfectBypass == JNI_TRUE);
        return ensureEngine().openStream(cfg) ? JNI_TRUE : JNI_FALSE;
    } catch (const std::exception& e) {
        throwJavaException(env, "java/lang/RuntimeException", e.what());
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeCloseStream(JNIEnv*, jobject) {
    ensureEngine().closeStream();
}

JNIEXPORT jboolean JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeStart(JNIEnv*, jobject) {
    return ensureEngine().start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativePause(JNIEnv*, jobject) {
    return ensureEngine().pause() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeStop(JNIEnv*, jobject) {
    ensureEngine().stop();
}

JNIEXPORT jint JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativePushPcmFloat(
    JNIEnv* env,
    jobject,
    jfloatArray pcmData,
    jint numFrames
) {
    if (pcmData == nullptr) {
        throwJavaException(env, "java/lang/IllegalArgumentException", "PCM array must not be null");
        return 0;
    }
    if (numFrames <= 0 || numFrames > kMaxPushFrames) {
        throwJavaException(env, "java/lang/IllegalArgumentException", "numFrames out of valid bounds");
        return 0;
    }

    const jsize len = env->GetArrayLength(pcmData);
    if (len <= 0) {
        throwJavaException(env, "java/lang/IllegalArgumentException", "PCM array must not be empty");
        return 0;
    }

    try {
        sonora::OboeAudioEngine& engine = ensureEngine();
        const size_t channels = std::max<size_t>(1, engine.getActiveChannelCount());
        const uint64_t requiredSamples =
            static_cast<uint64_t>(numFrames) * static_cast<uint64_t>(channels);
        if (requiredSamples == 0 || requiredSamples > static_cast<uint64_t>(len)) {
            throwJavaException(
                env,
                "java/lang/IllegalArgumentException",
                "PCM array length is smaller than numFrames * channels"
            );
            return 0;
        }

        const jsize copyCount = static_cast<jsize>(requiredSamples);
        std::vector<float> buf(static_cast<size_t>(copyCount));
        env->GetFloatArrayRegion(pcmData, 0, copyCount, buf.data());
        if (env->ExceptionCheck()) {
            return 0;
        }
        return static_cast<jint>(engine.pushPcmFloat(buf.data(), static_cast<size_t>(numFrames)));
    } catch (const std::exception& e) {
        throwJavaException(env, "java/lang/RuntimeException", e.what());
        return 0;
    }
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeSetBitPerfectBypass(
    JNIEnv*, jobject, jboolean enabled
) {
    ensureEngine().setBitPerfectBypass(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeSetEqBandGainDb(
    JNIEnv*, jobject, jint bandIndex, jfloat gainDb
) {
    if (bandIndex >= 0) {
        ensureEngine().setBandGainDb(static_cast<size_t>(bandIndex), gainDb);
    }
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeSetReplayGainDb(
    JNIEnv*, jobject, jfloat gainDb
) {
    ensureEngine().setReplayGainDb(gainDb);
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeSetVolume(
    JNIEnv*, jobject, jfloat linearGain
) {
    ensureEngine().setVolume(linearGain);
}

JNIEXPORT jfloatArray JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeReadCaptureMono(
    JNIEnv* env, jobject, jint maxSamples
) {
    const jint clamped = std::clamp<jint>(maxSamples, 0, kMaxCaptureSamples);
    if (clamped == 0) {
        jfloatArray empty = env->NewFloatArray(0);
        if (empty == nullptr || env->ExceptionCheck()) return nullptr;
        return empty;
    }
    try {
        std::vector<float> buf(static_cast<size_t>(clamped), 0.0f);
        const size_t read = ensureEngine().copyCaptureSamples(buf.data(), static_cast<size_t>(clamped));
        const jsize outLen = static_cast<jsize>(std::min<size_t>(read, static_cast<size_t>(clamped)));
        jfloatArray out = env->NewFloatArray(outLen);
        if (out == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        if (outLen > 0) {
            env->SetFloatArrayRegion(out, 0, outLen, buf.data());
            if (env->ExceptionCheck()) {
                env->DeleteLocalRef(out);
                return nullptr;
            }
        }
        return out;
    } catch (const std::exception& e) {
        throwJavaException(env, "java/lang/RuntimeException", e.what());
        return nullptr;
    }
}

JNIEXPORT jdoubleArray JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeGetTelemetry(JNIEnv* env, jobject) {
    try {
        const auto t = ensureEngine().getTelemetry();
        jdouble values[11] = {
            t.isOpen ? 1.0 : 0.0,
            t.isPlaying ? 1.0 : 0.0,
            t.isExclusive ? 1.0 : 0.0,
            t.isBitPerfect ? 1.0 : 0.0,
            static_cast<double>(t.sampleRate),
            static_cast<double>(t.channelCount),
            static_cast<double>(t.framesPerBurst),
            static_cast<double>(t.bufferSizeInFrames),
            static_cast<double>(t.xRunCount),
            static_cast<double>(t.ringUnderrunCount),
            t.estimatedLatencyMs
        };
        jdoubleArray arr = env->NewDoubleArray(11);
        if (arr == nullptr || env->ExceptionCheck()) {
            return nullptr;
        }
        env->SetDoubleArrayRegion(arr, 0, 11, values);
        if (env->ExceptionCheck()) {
            env->DeleteLocalRef(arr);
            return nullptr;
        }
        return arr;
    } catch (const std::exception& e) {
        throwJavaException(env, "java/lang/RuntimeException", e.what());
        return nullptr;
    }
}

}  // extern "C"

#endif  // OBOE_HOST_TEST
