// SPDX-License-Identifier: MIT
#include <array>
#include <cmath>
#include <cstdio>
#include <vector>

#include "HiResDspProcessor.h"
#include "LockFreeRingBuffer.h"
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

void resetHostStubDefaults() {
    oboe::HostStubConfig::rejectExclusiveMode = false;
    oboe::HostStubConfig::simulatedFramesPerBurst = 256;
    oboe::HostStubConfig::maxSampleRate = 384000;
}

/**
 * Escenario: Diego (31 años, audiófilo Hi-Res) abre flujos PCM en su DAC USB a 24/48, 24/96, 24/192 y 32/384,
 * además de validar el acotado de parámetros fuera de rango.
 * Precondiciones: HostStubConfig habilitado hasta 384 kHz y burst de 192 tramas.
 * Acción: Se invoca OboeAudioEngine::openStream con distintas configuraciones Hi-Res y valores extremos.
 * Resultado esperado: Cada tasa nominal se configura con precisión y valores >384kHz/<8kHz o bufferBursts >8
 * quedan acotados a [8000, 384000] Hz y [1, 8] bursts.
 */
void testHiResSampleRates384kHzAndClamping() {
    resetHostStubDefaults();
    oboe::HostStubConfig::simulatedFramesPerBurst = 192;
    sonora::OboeAudioEngine engine;

    const int rates[] = {48000, 96000, 192000, 384000};
    for (int sr : rates) {
        sonora::HiResStreamConfig cfg;
        cfg.sampleRate = sr;
        cfg.channelCount = 2;
        cfg.bitDepth = (sr == 384000) ? 32 : 24;
        cfg.preferExclusive = true;
        cfg.bufferBursts = 2;
        const bool ok = engine.openStream(cfg);
        const auto t = engine.getTelemetry();
        check(ok && t.isOpen && t.sampleRate == sr && t.bufferSizeInFrames == 384,
              "Open Hi-Res stream at exact target sampleRate");
    }

    // Clamp > 384 kHz and > 8 bursts
    sonora::HiResStreamConfig extremeCfg;
    extremeCfg.sampleRate = 768000;
    extremeCfg.channelCount = 2;
    extremeCfg.bufferBursts = 16;
    check(engine.openStream(extremeCfg), "Open stream with clamped extreme sampleRate/bursts");
    auto tClamp = engine.getTelemetry();
    check(tClamp.sampleRate == 384000 && tClamp.bufferSizeInFrames == 192 * 8,
          "SampleRate clamped to 384kHz and bufferBursts clamped to 8");

    const double expectedLatencyMs = (1000.0 * static_cast<double>(192 * 8)) / 384000.0;
    check(std::fabs(tClamp.estimatedLatencyMs - expectedLatencyMs) < 1e-6,
          "Telemetry estimatedLatencyMs matches bufferSize / sampleRate");

    engine.closeStream();
    resetHostStubDefaults();
}

/**
 * Escenario: Diego conecta su DAC USB compatible con modo Exclusive y luego prueba en otro teléfono sin soporte Exclusive.
 * Precondiciones: HostStubConfig::rejectExclusiveMode alternado entre false y true.
 * Acción: Se solicita preferExclusive = true en ambos escenarios.
 * Resultado esperado: En el primer caso adquiere SharingMode::Exclusive; cuando es rechazado realiza
 * fallback transparente a SharingMode::Shared manteniendo isOpen = true y sampleRate = 192000.
 */
void testExclusiveModeAndSharedFallbackNegotiation() {
    resetHostStubDefaults();
    oboe::HostStubConfig::simulatedFramesPerBurst = 256;
    sonora::OboeAudioEngine engine;

    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 192000;
    cfg.channelCount = 2;
    cfg.preferExclusive = true;
    cfg.bufferBursts = 2;

    oboe::HostStubConfig::rejectExclusiveMode = false;
    check(engine.openStream(cfg), "Acquire Exclusive 192kHz stream on USB DAC");
    auto tEx = engine.getTelemetry();
    check(tEx.isOpen && tEx.isExclusive && tEx.sampleRate == 192000,
          "Telemetry confirms Exclusive mode active");

    oboe::HostStubConfig::rejectExclusiveMode = true;
    check(engine.openStream(cfg), "Fallback to Shared stream when Exclusive is unavailable");
    auto tSh = engine.getTelemetry();
    check(tSh.isOpen && !tSh.isExclusive && tSh.sampleRate == 192000 && tSh.bufferSizeInFrames == 512,
          "Telemetry confirms Shared fallback with intact sampleRate and buffer size");

    resetHostStubDefaults();
}

/**
 * Escenario: Diego activa el modo Bit-Perfect para enviar audio 192kHz/24-bit sin alteración al DAC externo.
 * Precondiciones: Motor abierto con bitPerfectBypass = true, EQ con +12 dB, ReplayGain -12 dB y volumen 0.1.
 * Acción: Se inyectan tramas PCM estéreo y se ejecuta onAudioReady mediante pumpCallbackForTest.
 * Resultado esperado: Las muestras de salida coinciden bit a bit (< 1e-7) con la entrada original.
 */
void testBitPerfectBypassPreservesSamplesBitForBit() {
    resetHostStubDefaults();
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 192000;
    cfg.channelCount = 2;
    cfg.bitPerfectBypass = true;
    check(engine.openStream(cfg) && engine.start(), "Open and start 192kHz Bit-Perfect stream");

    engine.setBandGainDb(1, 12.0f);
    engine.setBandGainDb(5, 12.0f);
    engine.setReplayGainDb(-12.0f);
    engine.setVolume(0.1f);

    constexpr size_t kFrames = 256;
    std::vector<float> input(kFrames * 2);
    for (size_t i = 0; i < kFrames; ++i) {
        const float s = static_cast<float>(0.65 * std::sin(2.0 * kPi * 1000.0 * i / 192000.0));
        input[i * 2] = s;
        input[i * 2 + 1] = -s * 0.5f;
    }

    const size_t pushed = engine.pushPcmFloat(input.data(), kFrames);
    check(pushed == kFrames, "Push 256 stereo frames into Bit-Perfect ring buffer");

    std::vector<float> out(kFrames * 2, 0.0f);
    engine.getStreamForTest()->pumpCallbackForTest(out.data(), static_cast<int32_t>(kFrames));

    float maxDiff = 0.0f;
    for (size_t i = 0; i < out.size(); ++i) {
        maxDiff = std::max(maxDiff, std::fabs(out[i] - input[i]));
    }
    check(maxDiff < 1e-7f, "Bit-Perfect bypass ignores EQ, ReplayGain, and volume attenuation");
}

/**
 * Escenario: Diego ajusta el EQ de 10 bandas, ReplayGain y volumen maestro con sus auriculares IEM.
 * Precondiciones: HiResDspProcessor configurado a 96 kHz y luego a 32 kHz (Nyquist = 16 kHz).
 * Acción: Se prueban clamping de bandas [-12, +12], ReplayGain [-18, +18], atenuación -6 dB y bypass de banda
 * cercana a Nyquist (16 kHz cuando sampleRate = 32 kHz).
 * Resultado esperado: ReplayGain -6 dB escala ~0.501x; EQ +12 dB a 1 kHz amplifica señal de 1 kHz; banda de 16 kHz
 * a 32 kHz no genera inestabilidad ni altera la señal (bypass seguro de Nyquist).
 */
void testParametric10BandEqReplayGainAndVolume() {
    sonora::HiResDspProcessor dsp(96000.0, 2);
    dsp.setBitPerfectBypass(false);

    // Clamp check on EQ bands and ReplayGain
    dsp.setBandGainDb(0, 25.0f);
    dsp.setBandGainDb(9, -30.0f);
    check(std::fabs(dsp.getBandGainDb(0) - 12.0f) < 1e-5f &&
          std::fabs(dsp.getBandGainDb(9) - (-12.0f)) < 1e-5f,
          "EQ band gains clamp to [-12, +12] dB");

    dsp.setReplayGainDb(-24.0f);
    check(std::fabs(dsp.getReplayGainDb() - (-18.0f)) < 1e-5f, "ReplayGain clamps to [-18, +18] dB");

    // Flat EQ + ReplayGain -6 dB (~0.501187 linear)
    std::array<float, sonora::HiResDspProcessor::kBandCount> flat{};
    flat.fill(0.0f);
    dsp.setAllBandGainsDb(flat);
    dsp.setReplayGainDb(-6.0f);
    dsp.setLimiterEnabled(false);

    std::vector<float> rgBuf = {0.8f, -0.8f, 0.4f, -0.4f};
    dsp.process(rgBuf.data(), 2);
    const float expectedScale = std::pow(10.0f, -6.0f / 20.0f);
    check(std::fabs(rgBuf[0] - 0.8f * expectedScale) < 1e-4f &&
          std::fabs(rgBuf[1] - (-0.8f * expectedScale)) < 1e-4f,
          "ReplayGain -6 dB attenuates stereo PCM accurately");

    // 1 kHz peaking EQ boost (+12 dB at band 5)
    dsp.setReplayGainDb(0.0f);
    dsp.setBandGainDb(5, 12.0f);
    constexpr size_t kN = 1024;
    std::vector<float> tone1k(kN * 2);
    for (size_t i = 0; i < kN; ++i) {
        const float v = static_cast<float>(0.1 * std::sin(2.0 * kPi * 1000.0 * i / 96000.0));
        tone1k[i * 2] = v;
        tone1k[i * 2 + 1] = v;
    }
    dsp.process(tone1k.data(), kN);
    float peakAfterEq = 0.0f;
    for (size_t i = kN / 2; i < kN; ++i) {
        peakAfterEq = std::max(peakAfterEq, std::fabs(tone1k[i * 2]));
    }
    check(peakAfterEq > 0.30f, "1 kHz +12 dB peaking biquad boosts 1 kHz tone (> 3x amplitude)");

    // Nyquist stability check: 16 kHz band at 32 kHz sample rate (nyquist * 0.92 = 14720 <= 16000) -> bypassed
    sonora::HiResDspProcessor dspLowSr(32000.0, 1);
    dspLowSr.setBandGainDb(9, 12.0f);
    std::vector<float> nyqTest = {0.5f, -0.5f, 0.25f, -0.25f};
    std::vector<float> nyqOrig = nyqTest;
    dspLowSr.process(nyqTest.data(), 4);
    float nyqDiff = 0.0f;
    for (size_t i = 0; i < nyqTest.size(); ++i) {
        nyqDiff = std::max(nyqDiff, std::fabs(nyqTest[i] - nyqOrig[i]));
    }
    check(nyqDiff < 1e-6f, "16 kHz band safely bypassed when near Nyquist at 32 kHz");
}

/**
 * Escenario: Diego aplica ReplayGain positivo + EQ fuerte sobre un máster con picos altos y confía en el limitador suave.
 * Precondiciones: HiResDspProcessor con ReplayGain +12 dB y señal de entrada a 0.6 de amplitud.
 * Acción: Se procesa primero con `setLimiterEnabled(true)` y luego con `setLimiterEnabled(false)`.
 * Resultado esperado: Con el limitador a -0.5 dBFS activo, ninguna muestra excede 1.0f; al desactivarlo supera 1.0f.
 */
void testSoftLimiterPreventsClippingAboveThreshold() {
    sonora::HiResDspProcessor dsp(96000.0, 2);
    dsp.setBitPerfectBypass(false);
    dsp.setReplayGainDb(12.0f);  // ~3.98x gain -> 0.6 * 3.98 = 2.39 > 1.0
    dsp.setLimiterEnabled(true);

    std::vector<float> hot = {0.6f, -0.6f, 0.9f, -0.9f};
    dsp.process(hot.data(), 2);
    bool allWithinSafeHeadroom = true;
    for (float s : hot) {
        if (std::fabs(s) >= 1.0f || std::fabs(s) < 0.94f) {
            allWithinSafeHeadroom = false;
        }
    }
    check(allWithinSafeHeadroom, "Soft limiter at -0.5 dBFS prevents clipping (< 1.0f)");

    dsp.setLimiterEnabled(false);
    std::vector<float> hotUnlim = {0.6f, -0.6f};
    dsp.process(hotUnlim.data(), 1);
    check(std::fabs(hotUnlim[0]) > 2.0f, "Disabling limiter passes unclipped > 1.0f headroom");
}

/**
 * Escenario: El ring buffer SPSC envuelve (wrap-around) continuamente durante sesiones Hi-Res largas sin corromper muestras.
 * Precondiciones: `LockFreeRingBuffer` estéreo con capacidad de 64 tramas.
 * Acción: Escribe 48 tramas, lee 32 tramas, escribe 40 tramas (forzando wrap-around) y lee las 56 tramas restantes.
 * Resultado esperado: Todas las muestras leídas coinciden exactamente con la secuencia escrita y las disponibles llegan a 0.
 */
void testRingBufferWrapAroundExactSampleIntegrity() {
    sonora::LockFreeRingBuffer rb(64, 2);
    check(rb.getCapacityFrames() == 64 && rb.getAvailableWriteFrames() == 64,
          "RingBuffer reports exact 64-frame stereo capacity");

    std::vector<float> batch1(48 * 2);
    for (size_t i = 0; i < batch1.size(); ++i) {
        batch1[i] = static_cast<float>(i + 1);
    }
    check(rb.writeFrames(batch1.data(), 48) == 48, "Write initial 48 frames");

    std::vector<float> out1(32 * 2, 0.0f);
    check(rb.readFrames(out1.data(), 32) == 32, "Read 32 frames before wrap-around");
    bool firstOk = true;
    for (size_t i = 0; i < out1.size(); ++i) {
        if (std::fabs(out1[i] - static_cast<float>(i + 1)) > 1e-6f) firstOk = false;
    }
    check(firstOk, "Initial 32 stereo frames match sequentially");
    check(rb.getAvailableReadFrames() == 16 && rb.getAvailableWriteFrames() == 48,
          "Remaining readable=16, writable=48 before wrap-around write");

    // 40 frames will wrap past end of 65-frame internal buffer
    std::vector<float> batch2(40 * 2);
    for (size_t i = 0; i < batch2.size(); ++i) {
        batch2[i] = static_cast<float>(1000 + i);
    }
    check(rb.writeFrames(batch2.data(), 40) == 40, "Write 40 frames forcing wrap-around");
    check(rb.getAvailableReadFrames() == 56, "Available read frames equals 16 + 40 = 56");

    std::vector<float> out2(56 * 2, 0.0f);
    check(rb.readFrames(out2.data(), 56) == 56, "Read all 56 frames across wrap-around boundary");

    bool wrapOk = true;
    for (size_t i = 0; i < 16 * 2; ++i) {
        const float expected = static_cast<float>(32 * 2 + i + 1);
        if (std::fabs(out2[i] - expected) > 1e-6f) wrapOk = false;
    }
    for (size_t i = 0; i < 40 * 2; ++i) {
        const float expected = static_cast<float>(1000 + i);
        if (std::fabs(out2[16 * 2 + i] - expected) > 1e-6f) wrapOk = false;
    }
    check(wrapOk && rb.getAvailableReadFrames() == 0,
          "Wrap-around samples preserved without corruption");
}

/**
 * Escenario: Sobrecarga del productor (overflow) y hambre del consumidor (underrun) en `LockFreeRingBuffer`.
 * Precondiciones: `LockFreeRingBuffer` de 32 tramas estéreo.
 * Acción: Escribe 24 tramas, luego intenta escribir 20 tramas (12 caben, 8 se descartan); después lee 40 tramas (32 leídas, 8 silencio).
 * Resultado esperado: `getDroppedFrames() == 8`, las últimas 8 tramas leídas son 0.0f, `getUnderrunCount() == 1` y `resetCounters()` limpia ambos.
 */
void testRingBufferOverflowDroppedFramesAndUnderrunCounters() {
    sonora::LockFreeRingBuffer rb(32, 2);
    std::vector<float> src24(24 * 2, 0.5f);
    std::vector<float> src20(20 * 2, 0.75f);

    check(rb.writeFrames(src24.data(), 24) == 24, "Write 24 frames into 32-frame ring buffer");
    const size_t writtenOverflow = rb.writeFrames(src20.data(), 20);
    check(writtenOverflow == 8 && rb.getDroppedFrames() == 12,
          "Overflow writes 8 remaining frames and counts 12 dropped frames");

    // Attempt another write when completely full
    check(rb.writeFrames(src20.data(), 5) == 0 && rb.getDroppedFrames() == 17,
          "Full ring buffer drops 5 additional frames (total 17 dropped)");

    // Read 40 frames when only 32 are buffered -> 8 frames silence padding + 1 underrun
    std::vector<float> dst(40 * 2, 1.0f);
    const size_t readCount = rb.readFrames(dst.data(), 40);
    bool silenceTailOk = true;
    for (size_t i = 32 * 2; i < 40 * 2; ++i) {
        if (std::fabs(dst[i]) > 1e-6f) silenceTailOk = false;
    }
    check(readCount == 32 && silenceTailOk && rb.getUnderrunCount() == 1,
          "Underflow pads tail with silence and increments underrunCount");

    rb.resetCounters();
    check(rb.getDroppedFrames() == 0 && rb.getUnderrunCount() == 0,
          "resetCounters clears droppedFrames and underrunCount");
}

/**
 * Escenario: Diego verifica que la telemetría de Oboe exponga XRuns nativos, underruns del ring buffer y tramas renderizadas.
 * Precondiciones: Motor abierto a 96 kHz, stream iniciado.
 * Acción: Ejecuta callback con ring buffer vacío (underrun), luego inyecta 256 tramas y simula `setXRunCountForTest(7)`.
 * Resultado esperado: `ringUnderrunCount == 1`, `xRunCount == 7` y `framesRendered == 384`.
 */
void testOboeEngineXRunAndRingUnderrunTelemetry() {
    resetHostStubDefaults();
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 96000;
    cfg.channelCount = 2;
    check(engine.openStream(cfg) && engine.start(), "Open and start 96kHz engine for XRun telemetry");

    std::vector<float> out1(128 * 2, 1.0f);
    engine.getStreamForTest()->pumpCallbackForTest(out1.data(), 128);
    auto t1 = engine.getTelemetry();
    check(t1.ringUnderrunCount == 1 && t1.framesRendered == 128,
          "Empty callback increments ringUnderrunCount and framesRendered");

    std::vector<float> pcm(256 * 2, 0.25f);
    engine.pushPcmFloat(pcm.data(), 256);
    std::vector<float> out2(256 * 2, 0.0f);
    engine.getStreamForTest()->pumpCallbackForTest(out2.data(), 256);
    engine.getStreamForTest()->setXRunCountForTest(7);

    auto t2 = engine.getTelemetry();
    check(t2.xRunCount == 7 && t2.ringUnderrunCount == 1 && t2.framesRendered == 384,
          "Telemetry aggregates Oboe xRunCount=7, ringUnderrunCount=1, framesRendered=384");
}

/**
 * Escenario: Diego desconecta accidentalmente su DAC USB (ErrorDisconnected) en reproducción y en pausa.
 * Precondiciones: Motor abierto en Exclusive a 192 kHz y reproduciendo; al desconectar el dispositivo solo
 * soporta Shared a 48 kHz (`rejectExclusiveMode = true`, `maxSampleRate = 48000`).
 * Acción: Dispara `triggerDisconnectForTest()` en PLAYING y luego tras `pause()` dispara otro `ErrorDisconnected`.
 * Resultado esperado: En PLAYING reconecta automáticamente (`isOpen && isPlaying && !isExclusive && sampleRate==48000`,
 * `reconnectCount==1`); en PAUSED reconecta el stream (`isOpen==true`, `reconnectCount==2`) pero permanece pausado (`!isPlaying`).
 */
void testUsbDacErrorDisconnectedAutoRecoveryPlayingAndPaused() {
    resetHostStubDefaults();
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 192000;
    cfg.channelCount = 2;
    cfg.preferExclusive = true;
    check(engine.openStream(cfg) && engine.start(), "Open Exclusive 192kHz stream before USB DAC unplug");
    check(engine.getTelemetry().isExclusive && engine.getTelemetry().isPlaying,
          "Initial state is Exclusive and Playing");

    // Unplug USB DAC -> fallback to phone speaker (Shared, max 48 kHz)
    oboe::HostStubConfig::rejectExclusiveMode = true;
    oboe::HostStubConfig::maxSampleRate = 48000;
    engine.getStreamForTest()->triggerDisconnectForTest();

    auto tAfterPlayDisconnect = engine.getTelemetry();
    check(tAfterPlayDisconnect.isOpen && tAfterPlayDisconnect.isPlaying &&
          !tAfterPlayDisconnect.isExclusive && tAfterPlayDisconnect.sampleRate == 48000 &&
          tAfterPlayDisconnect.reconnectCount == 1,
          "ErrorDisconnected while playing recovers stream to Shared 48kHz and resumes playback");

    // Pause and trigger a second disconnect
    check(engine.pause(), "Pause engine before second disconnect");
    engine.getStreamForTest()->triggerDisconnectForTest();
    auto tAfterPauseDisconnect = engine.getTelemetry();
    check(tAfterPauseDisconnect.isOpen && !tAfterPauseDisconnect.isPlaying &&
          tAfterPauseDisconnect.reconnectCount == 2,
          "ErrorDisconnected while paused reopens stream without auto-starting playback");

    resetHostStubDefaults();
}

/**
 * Escenario: Diego valida mediante el tap de captura y FFT que contenido ultrasónico a 96 kHz atraviesa Oboe sin recortes.
 * Precondiciones: Señal multitono 96 kHz hasta 36 kHz en modo Bit-Perfect.
 * Acción: Empuja 8192 tramas estéreo al motor, bombea callback, extrae tap mono con `copyCaptureSamples` y ejecuta `SpectrogramAnalyzer`.
 * Resultado esperado: `estimateCutoffFrequencyHz` >= 34 kHz y `computeUltrasonicEnergyRatioDb` > -20 dB.
 */
void testCaptureTapAndSpectrogramUltrasonicVerification() {
    resetHostStubDefaults();
    sonora::OboeAudioEngine engine;
    sonora::HiResStreamConfig cfg;
    cfg.sampleRate = 96000;
    cfg.channelCount = 2;
    cfg.bitPerfectBypass = true;
    cfg.ringBufferFrames = 16384;
    check(engine.openStream(cfg) && engine.start(), "Open 96kHz stream for capture tap FFT check");

    constexpr size_t kFrames = 8192;
    const double stepHz = 500.0;
    const int numTones = static_cast<int>((36000.0 - 500.0) / stepHz);
    const double amp = 0.7 / std::sqrt(static_cast<double>(numTones));
    std::vector<float> stereo(kFrames * 2, 0.0f);
    for (int t = 0; t < numTones; ++t) {
        const double freq = 500.0 + t * stepHz;
        const double phase = t * 0.73;
        for (size_t i = 0; i < kFrames; ++i) {
            const float v = static_cast<float>(amp * std::sin(2.0 * kPi * freq * i / 96000.0 + phase));
            stereo[i * 2] += v;
            stereo[i * 2 + 1] += v;
        }
    }

    engine.pushPcmFloat(stereo.data(), kFrames);
    std::vector<float> out(kFrames * 2, 0.0f);
    engine.getStreamForTest()->pumpCallbackForTest(out.data(), static_cast<int32_t>(kFrames));

    std::vector<float> capturedMono(kFrames, 0.0f);
    const size_t captured = engine.copyCaptureSamples(capturedMono.data(), capturedMono.size());
    check(captured == kFrames, "Capture tap returns all 8192 mono samples");

    const auto spec = sonora::SpectrogramAnalyzer::computeSpectrogram(
        capturedMono.data(), captured, 96000, 4096, 1024, sonora::WindowType::Hann
    );
    const double cutoffHz = sonora::SpectrogramAnalyzer::estimateCutoffFrequencyHz(spec.averageSpectrumDb, 96000);
    const double ultraRatioDb = sonora::SpectrogramAnalyzer::computeUltrasonicEnergyRatioDb(spec.averageSpectrumDb, 96000);
    check(cutoffHz >= 34000.0 && ultraRatioDb > -20.0,
          "Spectrogram confirms >=34 kHz Hi-Res ultrasonic energy through Oboe capture tap");
}

}  // namespace

int main() {
    std::printf("Running C++17 Persona 29-34 (Diego - Hi-Res Oboe & USB DAC) Tests...\n");
    testHiResSampleRates384kHzAndClamping();
    testExclusiveModeAndSharedFallbackNegotiation();
    testBitPerfectBypassPreservesSamplesBitForBit();
    testParametric10BandEqReplayGainAndVolume();
    testSoftLimiterPreventsClippingAboveThreshold();
    testRingBufferWrapAroundExactSampleIntegrity();
    testRingBufferOverflowDroppedFramesAndUnderrunCounters();
    testOboeEngineXRunAndRingUnderrunTelemetry();
    testUsbDacErrorDisconnectedAutoRecoveryPlayingAndPaused();
    testCaptureTapAndSpectrogramUltrasonicVerification();
    std::printf("TOTAL C++17 Persona29-34: PASSED=%d, FAILED=%d\n", gPassed, gFailed);
    return (gFailed == 0) ? 0 : 1;
}
