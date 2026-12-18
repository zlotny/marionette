#include <jni.h>
#include <vector>
#include "api/scoped_refptr.h"
#include <webrtc/modules/audio_processing/include/audio_processing.h>

namespace {

struct Canceller {
    rtc::scoped_refptr<webrtc::AudioProcessing> apm;
    int rate;
    std::vector<int16_t> mic;
    std::vector<int16_t> ref;
    std::vector<int16_t> scratch;
};

}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_marionette_voice_EchoCanceller_nativeCreate(JNIEnv *, jclass, jint rate) {
    auto *c = new Canceller();
    c->rate = rate;
    c->apm = webrtc::AudioProcessingBuilder().Create();
    if (!c->apm) {
        delete c;
        return 0;
    }
    webrtc::AudioProcessing::Config config;
    config.echo_canceller.enabled = true;
    config.high_pass_filter.enabled = true;
    c->apm->ApplyConfig(config);
    return reinterpret_cast<jlong>(c);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_marionette_voice_EchoCanceller_nativeProcess(JNIEnv *env, jclass, jlong handle, jshortArray mic, jshortArray ref, jshortArray out, jint samples) {
    auto *c = reinterpret_cast<Canceller *>(handle);
    if (!c || !mic || !ref || !out || samples <= 0) return JNI_FALSE;
    if (env->GetArrayLength(mic) < samples || env->GetArrayLength(ref) < samples || env->GetArrayLength(out) < samples) return JNI_FALSE;
    webrtc::StreamConfig config(c->rate, 1);
    const int block = c->rate / 100;
    c->mic.resize(samples);
    c->ref.resize(samples);
    c->scratch.resize(block);
    env->GetShortArrayRegion(mic, 0, samples, c->mic.data());
    env->GetShortArrayRegion(ref, 0, samples, c->ref.data());
    bool ok = true;
    for (int at = 0; ok && at + block <= samples; at += block) {
        ok = c->apm->ProcessReverseStream(c->ref.data() + at, config, config, c->scratch.data()) == 0;
        c->apm->set_stream_delay_ms(0);
        ok = ok && c->apm->ProcessStream(c->mic.data() + at, config, config, c->mic.data() + at) == 0;
    }
    if (ok) env->SetShortArrayRegion(out, 0, samples, c->mic.data());
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_marionette_voice_EchoCanceller_nativeDestroy(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Canceller *>(handle);
}

namespace {

struct Denoiser {
    rtc::scoped_refptr<webrtc::AudioProcessing> apm;
    int rate;
    std::vector<int16_t> buffer;
};

}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_marionette_voice_Denoiser_nativeCreate(JNIEnv *, jclass, jint rate) {
    auto *d = new Denoiser();
    d->rate = rate;
    d->apm = webrtc::AudioProcessingBuilder().Create();
    if (!d->apm) {
        delete d;
        return 0;
    }
    webrtc::AudioProcessing::Config config;
    config.noise_suppression.enabled = true;
    config.noise_suppression.level = webrtc::AudioProcessing::Config::NoiseSuppression::kHigh;
    d->apm->ApplyConfig(config);
    return reinterpret_cast<jlong>(d);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_marionette_voice_Denoiser_nativeProcess(JNIEnv *env, jclass, jlong handle, jshortArray in, jshortArray out, jint samples) {
    auto *d = reinterpret_cast<Denoiser *>(handle);
    if (!d || !in || !out || samples <= 0) return JNI_FALSE;
    if (env->GetArrayLength(in) < samples || env->GetArrayLength(out) < samples) return JNI_FALSE;
    webrtc::StreamConfig config(d->rate, 1);
    const int block = d->rate / 100;
    d->buffer.resize(samples);
    env->GetShortArrayRegion(in, 0, samples, d->buffer.data());
    bool ok = true;
    for (int at = 0; ok && at + block <= samples; at += block) {
        ok = d->apm->ProcessStream(d->buffer.data() + at, config, config, d->buffer.data() + at) == 0;
    }
    if (ok) env->SetShortArrayRegion(out, 0, samples, d->buffer.data());
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_marionette_voice_Denoiser_nativeDestroy(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Denoiser *>(handle);
}
