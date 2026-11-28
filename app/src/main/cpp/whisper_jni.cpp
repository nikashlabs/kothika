// JNI bridge between Murmur and whisper.cpp. Kept deliberately small: load a model, transcribe
// 16 kHz mono float samples, report progress and allow cancelling. No callbacks into the JVM;
// Kotlin polls progress and sets the cancel flag.

#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <string>
#include <vector>

#include "ggml-backend.h"
#include "whisper.h"

#define TAG "WhisperNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

namespace {

struct Job {
    std::atomic<bool> cancelled{false};
    std::atomic<int> progress{0};
};

std::string to_string(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

// Whisper output is UTF-8; NewStringUTF wants modified UTF-8, so build the String from bytes.
jstring new_string(JNIEnv * env, const std::string & utf8) {
    jbyteArray bytes = env->NewByteArray((jsize) utf8.size());
    env->SetByteArrayRegion(bytes, 0, (jsize) utf8.size(), (const jbyte *) utf8.data());
    jclass string_class = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    auto result = (jstring) env->NewObject(string_class, ctor, bytes, charset);
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    env->DeleteLocalRef(string_class);
    return result;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_loadBackends(JNIEnv * env, jobject, jstring dir) {
    // whisper.cpp and ggml log to stderr, which Android drops; send it to logcat instead.
    whisper_log_set([](ggml_log_level level, const char * text, void *) {
        if (level >= GGML_LOG_LEVEL_INFO) __android_log_write(level >= GGML_LOG_LEVEL_WARN ? ANDROID_LOG_WARN : ANDROID_LOG_INFO, "whisper", text);
    }, nullptr);
    std::string path = to_string(env, dir);
    ggml_backend_load_all_from_path(path.c_str());
    LOGI("System info: %s", whisper_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_initContext(JNIEnv * env, jobject, jstring model_path) {
    std::string path = to_string(env, model_path);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    whisper_context * ctx = whisper_init_from_file_with_params(path.c_str(), params);
    if (ctx == nullptr) LOGW("Could not load model %s", path.c_str());
    return (jlong) ctx;
}

JNIEXPORT void JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_freeContext(JNIEnv *, jobject, jlong ctx) {
    if (ctx != 0) whisper_free((whisper_context *) ctx);
}

JNIEXPORT jlong JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_newJob(JNIEnv *, jobject) {
    return (jlong) new Job();
}

JNIEXPORT void JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_freeJob(JNIEnv *, jobject, jlong job) {
    delete (Job *) job;
}

JNIEXPORT void JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_cancel(JNIEnv *, jobject, jlong job) {
    ((Job *) job)->cancelled = true;
}

JNIEXPORT jint JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_progress(JNIEnv *, jobject, jlong job) {
    return ((Job *) job)->progress.load();
}

// Voice detection (Silero), run separately from transcription: whisper.cpp's built-in path uses
// 4 threads for a model so small that starting them for every 32 ms slice costs far more than
// the work itself. With one thread it takes milliseconds.
JNIEXPORT jlong JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_vadInit(JNIEnv * env, jobject, jstring model_path) {
    std::string path = to_string(env, model_path);
    whisper_vad_context_params params = whisper_vad_default_context_params();
    params.n_threads = 1;
    params.use_gpu = false;
    return (jlong) whisper_vad_init_from_file_with_params(path.c_str(), params);
}

JNIEXPORT void JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_vadFree(JNIEnv *, jobject, jlong vad) {
    if (vad != 0) whisper_vad_free((whisper_vad_context *) vad);
}

// Only the speech in [samples]: segments joined with a short silence between them, as
// whisper.cpp does internally. Empty if nobody spoke. Null on failure.
JNIEXPORT jfloatArray JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_vadSpeech(JNIEnv * env, jobject, jlong vad_ptr, jfloatArray samples) {
    auto * vad = (whisper_vad_context *) vad_ptr;
    jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    whisper_vad_params params = whisper_vad_default_params();
    whisper_vad_segments * segments = whisper_vad_segments_from_samples(vad, params, pcm.data(), n);
    if (segments == nullptr) return nullptr;

    const int rate = WHISPER_SAMPLE_RATE;
    const int overlap = (int) (params.samples_overlap * rate);
    const int gap = rate / 10; // 100 ms of silence between segments
    std::vector<float> speech;
    int count = whisper_vad_segments_n_segments(segments);
    for (int i = 0; i < count; i++) {
        // Times are in hundredths of a second.
        int start = std::min((int) (whisper_vad_segments_get_segment_t0(segments, i) * rate / 100), n);
        int end = std::min((int) (whisper_vad_segments_get_segment_t1(segments, i) * rate / 100) + (i < count - 1 ? overlap : 0), n);
        if (end <= start) continue;
        if (!speech.empty()) speech.insert(speech.end(), gap, 0.0f);
        speech.insert(speech.end(), pcm.begin() + start, pcm.begin() + end);
    }
    whisper_vad_free_segments(segments);

    jfloatArray result = env->NewFloatArray((jsize) speech.size());
    env->SetFloatArrayRegion(result, 0, (jsize) speech.size(), speech.data());
    return result;
}

// Probability of each language in [codes] (e.g. "en", "bn") being the one spoken in [samples]
// (up to 30 s), from a multilingual model. Only the listed languages are compared, renormalised
// to sum to 1. Null on failure.
JNIEXPORT jfloatArray JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_detectLanguage(
        JNIEnv * env, jobject, jlong ctx_ptr, jfloatArray samples, jint threads, jobjectArray codes) {
    auto * ctx = (whisper_context *) ctx_ptr;
    jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());
    if (whisper_pcm_to_mel(ctx, pcm.data(), (int) pcm.size(), threads) != 0) return nullptr;

    std::vector<float> all(whisper_lang_max_id() + 1);
    if (whisper_lang_auto_detect(ctx, 0, threads, all.data()) < 0) return nullptr;

    jsize count = env->GetArrayLength(codes);
    std::vector<float> picked(count);
    float sum = 0;
    for (jsize i = 0; i < count; i++) {
        auto code = (jstring) env->GetObjectArrayElement(codes, i);
        int id = whisper_lang_id(to_string(env, code).c_str());
        env->DeleteLocalRef(code);
        picked[i] = id >= 0 ? all[id] : 0;
        sum += picked[i];
    }
    for (auto & p : picked) p = sum > 0 ? p / sum : 1.0f / count;

    jfloatArray result = env->NewFloatArray(count);
    env->SetFloatArrayRegion(result, 0, count, picked.data());
    return result;
}

// Returns the transcript as segments (roughly sentences), or null if it failed or was cancelled.
JNIEXPORT jobjectArray JNICALL
Java_com_smmehrab_murmur_transcription_WhisperNative_transcribe(
        JNIEnv * env, jobject, jlong ctx_ptr, jlong job_ptr, jfloatArray samples,
        jint threads, jstring language, jstring vad_model_path) {
    auto * ctx = (whisper_context *) ctx_ptr;
    auto * job = (Job *) job_ptr;

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    std::string lang = to_string(env, language);
    params.language = lang.c_str();
    params.translate = false;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.suppress_nst = true; // no "(music)"-style annotations

    std::string vad_path = to_string(env, vad_model_path);
    if (!vad_path.empty()) {
        // Skip silence: faster, and stops Whisper inventing words in quiet stretches.
        params.vad = true;
        params.vad_model_path = vad_path.c_str();
    }

    params.progress_callback = [](whisper_context *, whisper_state *, int progress, void * user_data) {
        ((Job *) user_data)->progress = progress;
    };
    params.progress_callback_user_data = job;
    params.abort_callback = [](void * user_data) -> bool {
        return ((Job *) user_data)->cancelled.load();
    };
    params.abort_callback_user_data = job;

    jsize n = env->GetArrayLength(samples);
    std::vector<float> pcm(n);
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());

    LOGI("Transcribing %d samples with %d threads", (int) pcm.size(), threads);
    int rc = whisper_full(ctx, params, pcm.data(), (int) pcm.size());
    whisper_print_timings(ctx);
    if (rc != 0 || job->cancelled) {
        LOGW("Transcription stopped (rc=%d, cancelled=%d)", rc, (int) job->cancelled.load());
        return nullptr;
    }

    int segments = whisper_full_n_segments(ctx);
    jclass string_class = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(segments, string_class, nullptr);
    for (int i = 0; i < segments; i++) {
        jstring text = new_string(env, whisper_full_get_segment_text(ctx, i));
        env->SetObjectArrayElement(result, i, text);
        env->DeleteLocalRef(text);
    }
    job->progress = 100;
    return result;
}

} // extern "C"
