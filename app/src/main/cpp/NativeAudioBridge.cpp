// SPDX-License-Identifier: MIT
#ifndef OBOE_HOST_TEST

#include <jni.h>
#include <memory>
#include <vector>

#include "OboeAudioEngine.h"
#include "SpectrogramAnalyzer.h"

namespace {
std::unique_ptr<sonora::OboeAudioEngine> gEngine;

sonora::OboeAudioEngine& ensureEngine() {
    if (!gEngine) {
        gEngine = std::make_unique<sonora::OboeAudioEngine>();
    }
    return *gEngine;
}
}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeOpenStream(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint sampleRate,
    jint channelCount,
    jint bitDepth,
    jboolean preferExclusive,
    jboolean bitPerfectBypass
) {
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = sampleRate;
    cfg.channelCount = channelCount;
    cfg.bitDepth = bitDepth;
    cfg.preferExclusive = (preferExclusive == JNI_TRUE);
    cfg.bitPerfectBypass = (bitPerfectBypass == JNI_TRUE);
    return ensureEngine().openStream(cfg) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeCloseStream(JNIEnv*, jobject) {
    if (gEngine) gEngine->closeStream();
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
    if (gEngine) gEngine->stop();
}

JNIEXPORT jint JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativePushPcmFloat(
    JNIEnv* env,
    jobject,
    jfloatArray pcmData,
    jint numFrames
) {
    if (!pcmData || numFrames <= 0) return 0;
    jsize len = env->GetArrayLength(pcmData);
    std::vector<float> buf(static_cast<size_t>(len));
    env->GetFloatArrayRegion(pcmData, 0, len, buf.data());
    return static_cast<jint>(ensureEngine().pushPcmFloat(buf.data(), static_cast<size_t>(numFrames)));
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
    if (maxSamples <= 0) return env->NewFloatArray(0);
    std::vector<float> buf(static_cast<size_t>(maxSamples), 0.0f);
    size_t read = ensureEngine().copyCaptureSamples(buf.data(), static_cast<size_t>(maxSamples));
    jfloatArray out = env->NewFloatArray(static_cast<jsize>(read));
    if (read > 0) {
        env->SetFloatArrayRegion(out, 0, static_cast<jsize>(read), buf.data());
    }
    return out;
}

JNIEXPORT jdoubleArray JNICALL
Java_org_hiresplayer_android_audio_OboeJniBridge_nativeGetTelemetry(JNIEnv* env, jobject) {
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
    env->SetDoubleArrayRegion(arr, 0, 11, values);
    return arr;
}

}  // extern "C"

#endif  // OBOE_HOST_TEST
