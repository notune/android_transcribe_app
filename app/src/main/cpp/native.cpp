// JNI bridge to transcribe.cpp. See engine/Native.kt for the Kotlin side.
//
// Text crosses the border as UTF-8 byte arrays, because JNI strings use a
// modified encoding that breaks characters outside the basic plane.

#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>

#include <atomic>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include "transcribe.h"
#include "transcribe/langid.h"
#include "transcribe/vad.h"

#define LOG(level, ...) __android_log_print(level, "OfflineVoice", __VA_ARGS__)

namespace {

struct Recognizer {
    transcribe_model *   model   = nullptr;
    transcribe_session * offline = nullptr;
    transcribe_session * stream  = nullptr;
    int                  threads = 0;

    // Runs carry growing numbers. A run stops once its number is cancelled, so
    // a cancel that arrives before the run has started is not lost.
    std::atomic<int64_t> current{0};
    std::atomic<int64_t> cancelled{0};

    ~Recognizer() {
        transcribe_session_free(offline);
        transcribe_session_free(stream);
        transcribe_model_free(model);
    }
};

struct Vad {
    transcribe_model *       model   = nullptr;
    transcribe_vad_session * session = nullptr;

    ~Vad() {
        transcribe_vad_session_free(session);
        transcribe_model_free(model);
    }
};

struct LangId {
    transcribe_model *            model   = nullptr;
    transcribe_langid_session *   session = nullptr;

    ~LangId() {
        transcribe_langid_session_free(session);
        transcribe_model_free(model);
    }
};

bool should_abort(void * user) {
    const auto * r = static_cast<const Recognizer *>(user);
    return r->cancelled.load(std::memory_order_relaxed) >= r->current.load(std::memory_order_relaxed);
}

void on_log(transcribe_log_level level, const char * msg, void *) {
    if (level == TRANSCRIBE_LOG_LEVEL_ERROR) {
        LOG(ANDROID_LOG_ERROR, "%s", msg);
    } else if (level == TRANSCRIBE_LOG_LEVEL_WARN) {
        LOG(ANDROID_LOG_WARN, "%s", msg);
    }
}

std::string to_string(JNIEnv * env, jstring s) {
    if (s == nullptr) {
        return {};
    }
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string  out   = chars != nullptr ? chars : "";
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

jbyteArray to_bytes(JNIEnv * env, const char * text, size_t size) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(size));
    if (out != nullptr) {
        env->SetByteArrayRegion(out, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte *>(text));
    }
    return out;
}

void set_status(JNIEnv * env, jintArray out, int status) {
    const jint value = status;
    env->SetIntArrayRegion(out, 0, 1, &value);
}

std::vector<float> to_samples(JNIEnv * env, jfloatArray pcm, jint count) {
    std::vector<float> samples(static_cast<size_t>(count));
    env->GetFloatArrayRegion(pcm, 0, count, samples.data());
    return samples;
}

transcribe_status make_session(Recognizer & r, transcribe_session ** out) {
    if (*out != nullptr) {
        return TRANSCRIBE_OK;
    }
    transcribe_session_params params;
    transcribe_session_params_init(&params);
    params.n_threads               = r.threads;
    const transcribe_status status = transcribe_session_init(r.model, &params, out);
    if (status == TRANSCRIBE_OK) {
        transcribe_set_abort_callback(*out, should_abort, &r);
    }
    return status;
}

struct RunOptions {
    std::string           language;
    std::string           target;
    transcribe_run_params params;

    RunOptions(JNIEnv * env, jstring language_code, jstring translate_to) :
        language(to_string(env, language_code)),
        target(to_string(env, translate_to)) {
        transcribe_run_params_init(&params);
        params.timestamps = TRANSCRIBE_TIMESTAMPS_NONE;
        params.language   = language.empty() ? nullptr : language.c_str();
        if (!target.empty()) {
            params.task            = TRANSCRIBE_TASK_TRANSLATE;
            params.target_language = target.c_str();
        }
    }
};

std::string join(const char * const * items, int n) {
    std::string out;
    for (int i = 0; i < n; ++i) {
        out += (i > 0 ? "," : "");
        out += items[i];
    }
    return out;
}

jobjectArray describe(JNIEnv * env, const transcribe_model * model) {
    transcribe_capabilities caps;
    transcribe_capabilities_init(&caps);
    const bool asr = transcribe_model_get_capabilities(model, &caps) == TRANSCRIBE_OK;

    const auto meta = [&](const char * key) {
        const char * value = transcribe_model_meta_val_str(model, key);
        return std::string(value != nullptr ? value : "");
    };
    const std::string fields[] = {
        transcribe_model_arch_string(model),
        transcribe_model_variant_string(model),
        meta("general.name"),
        asr ? join(caps.languages, caps.n_languages) : "",
        std::to_string(static_cast<long long>(asr ? caps.max_audio_ms : 0)),
        std::string(asr ? "a" : "") + (asr && caps.supports_language_detect ? "d" : "") +
            (asr && caps.supports_translate ? "t" : "") + (asr && caps.supports_streaming ? "s" : ""),
        asr ? join(caps.translate_target_languages, caps.n_translate_target_languages) : "",
    };
    const jsize  n   = sizeof(fields) / sizeof(fields[0]);
    jobjectArray out = env->NewObjectArray(n, env->FindClass("java/lang/String"), nullptr);
    for (jsize i = 0; out != nullptr && i < n; ++i) {
        jstring s = env->NewStringUTF(fields[i].c_str());
        env->SetObjectArrayElement(out, i, s);
        env->DeleteLocalRef(s);
    }
    return out;
}

Recognizer * recognizer(jlong handle) {
    return reinterpret_cast<Recognizer *>(handle);
}

Vad * vad(jlong handle) {
    return reinterpret_cast<Vad *>(handle);
}

}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_dev_notune_transcribe_engine_Native_##name

// Load the first CPU module that this processor supports. `modules` lists
// library names, best first. `directory` only has to exist. Returns its name.
JNI(jstring, initialize)(JNIEnv * env, jobject, jobjectArray modules, jstring directory) {
    transcribe_log_set(on_log, nullptr);
    const jsize n = env->GetArrayLength(modules);
    for (jsize i = 0; i < n; ++i) {
        auto              item   = static_cast<jstring>(env->GetObjectArrayElement(modules, i));
        const std::string name   = to_string(env, item);
        void *            handle = dlopen(name.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (handle == nullptr) {
            LOG(ANDROID_LOG_WARN, "%s: %s", name.c_str(), dlerror());
            continue;
        }
        using Score      = int (*)();
        const auto score = reinterpret_cast<Score>(dlsym(handle, "ggml_backend_score"));
        if (score == nullptr || score() > 0) {
            // ggml loads the module named here in addition to the directory.
            setenv("GGML_BACKEND_PATH", name.c_str(), 1);
            const std::string       dir    = to_string(env, directory);
            const transcribe_status status = transcribe_init_backends(dir.c_str());
            if (status != TRANSCRIBE_OK) {
                LOG(ANDROID_LOG_ERROR, "backend: %s", transcribe_status_string(status));
                return nullptr;
            }
            return item;
        }
        dlclose(handle);
        env->DeleteLocalRef(item);
    }
    return nullptr;
}

JNI(jstring, version)(JNIEnv * env, jobject) {
    return env->NewStringUTF(transcribe_version());
}

JNI(jstring, statusText)(JNIEnv * env, jobject, jint status) {
    return env->NewStringUTF(transcribe_status_string(status));
}

// Read only the header of a model file.
JNI(jobjectArray, inspect)(JNIEnv * env, jobject, jstring path, jintArray status_out) {
    transcribe_model_load_params params;
    transcribe_model_load_params_init(&params);
    params.metadata_only           = true;
    transcribe_model *      model  = nullptr;
    const transcribe_status status = transcribe_model_load_file(to_string(env, path).c_str(), &params, &model);
    set_status(env, status_out, status);
    if (status != TRANSCRIBE_OK) {
        return nullptr;
    }
    jobjectArray out = describe(env, model);
    transcribe_model_free(model);
    return out;
}

JNI(jlong, open)(JNIEnv * env, jobject, jstring path, jint threads, jintArray status_out) {
    transcribe_model_load_params params;
    transcribe_model_load_params_init(&params);
    params.backend = TRANSCRIBE_BACKEND_CPU;
    auto r         = std::make_unique<Recognizer>();
    r->threads     = threads;

    transcribe_status status = transcribe_model_load_file(to_string(env, path).c_str(), &params, &r->model);
    if (status == TRANSCRIBE_OK && (transcribe_model_roles(r->model) & TRANSCRIBE_ROLE_ASR) == 0) {
        status = TRANSCRIBE_ERR_UNSUPPORTED_ROLE;
    }
    if (status == TRANSCRIBE_OK) {
        status = make_session(*r, &r->offline);
    }
    set_status(env, status_out, status);
    return status == TRANSCRIBE_OK ? reinterpret_cast<jlong>(r.release()) : 0;
}

JNI(jobjectArray, describe)(JNIEnv * env, jobject, jlong handle) {
    return describe(env, recognizer(handle)->model);
}

JNI(void, close)(JNIEnv *, jobject, jlong handle) {
    delete recognizer(handle);
}

// Returns the text, also for an incomplete result (see the status).
JNI(jbyteArray, run)(JNIEnv * env, jobject, jlong handle, jlong number, jfloatArray pcm, jint count,
                     jstring language, jstring translate_to, jintArray status_out) {
    Recognizer & r = *recognizer(handle);
    r.current.store(number);
    const std::vector<float> samples = to_samples(env, pcm, count);
    const RunOptions         options(env, language, translate_to);
    transcribe_status        status = make_session(r, &r.offline);
    if (status == TRANSCRIBE_OK) {
        status = transcribe_run(r.offline, samples.data(), count, &options.params);
    }
    set_status(env, status_out, status);
    const char * text = r.offline != nullptr ? transcribe_full_text(r.offline) : "";
    return to_bytes(env, text, std::strlen(text));
}

// Stop every run up to and including `number`. May be called from any thread.
JNI(void, cancel)(JNIEnv *, jobject, jlong handle, jlong number) {
    recognizer(handle)->cancelled.store(number);
}

JNI(jint, streamBegin)(JNIEnv * env, jobject, jlong handle, jlong number, jstring language) {
    Recognizer & r = *recognizer(handle);
    r.current.store(number);
    transcribe_status status = make_session(r, &r.stream);
    if (status != TRANSCRIBE_OK) {
        return status;
    }
    transcribe_stream_reset(r.stream);
    const RunOptions options(env, language, nullptr);
    return transcribe_stream_begin(r.stream, &options.params, nullptr);
}

JNI(jint, streamFeed)(JNIEnv * env, jobject, jlong handle, jlong number, jfloatArray pcm, jint count) {
    Recognizer & r = *recognizer(handle);
    r.current.store(number);
    const std::vector<float> samples = to_samples(env, pcm, count);
    return transcribe_stream_feed(r.stream, samples.data(), count, nullptr);
}

JNI(jint, streamFinish)(JNIEnv *, jobject, jlong handle, jlong number) {
    Recognizer & r = *recognizer(handle);
    r.current.store(number);
    return transcribe_stream_finalize(r.stream, nullptr);
}

// The part of the live text that will not change any more.
JNI(jbyteArray, streamText)(JNIEnv * env, jobject, jlong handle) {
    transcribe_stream_text text;
    transcribe_stream_text_init(&text);
    if (transcribe_stream_get_text(recognizer(handle)->stream, &text) != TRANSCRIBE_OK) {
        return to_bytes(env, "", 0);
    }
    return to_bytes(env, text.committed_text, text.committed_text_bytes);
}

JNI(void, streamClose)(JNIEnv *, jobject, jlong handle) {
    Recognizer & r = *recognizer(handle);
    transcribe_session_free(r.stream);
    r.stream = nullptr;
}

JNI(jlong, vadOpen)(JNIEnv * env, jobject, jstring path) {
    transcribe_model_load_params params;
    transcribe_model_load_params_init(&params);
    params.backend = TRANSCRIBE_BACKEND_CPU;
    auto v         = std::make_unique<Vad>();
    if (transcribe_model_load_file(to_string(env, path).c_str(), &params, &v->model) != TRANSCRIBE_OK) {
        return 0;
    }
    transcribe_vad_session_params session;
    transcribe_vad_session_params_init(&session);
    session.n_threads = 1;
    if (transcribe_vad_session_init(v->model, &session, &v->session) != TRANSCRIBE_OK) {
        return 0;
    }
    return reinterpret_cast<jlong>(v.release());
}

// Speech probability of every complete 512-sample frame, or null on an error.
JNI(jfloatArray, vadFeed)(JNIEnv * env, jobject, jlong handle, jfloatArray pcm, jint count) {
    Vad &                    v       = *vad(handle);
    const std::vector<float> samples = to_samples(env, pcm, count);
    if (transcribe_vad_stream_feed(v.session, samples.data(), count) != TRANSCRIBE_OK) {
        return nullptr;
    }
    transcribe_vad_result result;
    transcribe_vad_result_init(&result);
    transcribe_vad_get_result(v.session, &result);
    jfloatArray out = env->NewFloatArray(result.n_probs);
    if (out != nullptr && result.n_probs > 0) {
        env->SetFloatArrayRegion(out, 0, result.n_probs, transcribe_vad_probs(v.session));
    }
    return out;
}

JNI(void, vadReset)(JNIEnv *, jobject, jlong handle) {
    transcribe_vad_stream_reset(vad(handle)->session);
}

JNI(void, vadClose)(JNIEnv *, jobject, jlong handle) {
    delete vad(handle);
}

JNI(jlong, langidOpen)(JNIEnv * env, jobject, jstring path, jint threads) {
    transcribe_model_load_params params;
    transcribe_model_load_params_init(&params);
    params.backend = TRANSCRIBE_BACKEND_CPU;
    auto l         = std::make_unique<LangId>();
    if (transcribe_model_load_file(to_string(env, path).c_str(), &params, &l->model) != TRANSCRIBE_OK ||
        (transcribe_model_roles(l->model) & TRANSCRIBE_ROLE_LANGID) == 0) {
        return 0;
    }
    transcribe_langid_session_params session;
    transcribe_langid_session_params_init(&session);
    session.n_threads = threads;
    if (transcribe_langid_session_init(l->model, &session, &l->session) != TRANSCRIBE_OK) {
        return 0;
    }
    return reinterpret_cast<jlong>(l.release());
}

// The position in `allowed` of the most likely language, or -1 when the clip is
// too short or fewer than two codes are known to the model. Otherwise the best guess counts, however unsure.
JNI(jint, langidRun)(JNIEnv * env, jobject, jlong handle, jfloatArray pcm, jint count, jobjectArray allowed) {
    LangId &                  l = *reinterpret_cast<LangId *>(handle);
    std::vector<std::string>  codes;
    std::vector<int>          position;  // label index -> position in `allowed`
    std::vector<int32_t>      labels;
    const jsize               n = env->GetArrayLength(allowed);
    for (jsize i = 0; i < n; ++i) {
        auto              item  = static_cast<jstring>(env->GetObjectArrayElement(allowed, i));
        const std::string code  = to_string(env, item);
        env->DeleteLocalRef(item);
        const int32_t     label = transcribe_langid_label_index(l.model, code.c_str());
        bool              seen  = false;
        for (int32_t known : labels) {
            seen = seen || known == label;
        }
        if (label >= 0 && !seen) {
            codes.push_back(code);
            labels.push_back(label);
            position.push_back(i);
        }
    }
    if (codes.size() < 2) {
        return -1;
    }
    std::vector<const char *> names;
    for (const auto & code : codes) {
        names.push_back(code.c_str());
    }
    transcribe_langid_params params;
    transcribe_langid_params_init(&params);
    params.allowed   = names.data();
    params.n_allowed = static_cast<int32_t>(names.size());

    const std::vector<float> samples = to_samples(env, pcm, count);
    if (transcribe_langid_run(l.session, samples.data(), count, &params) != TRANSCRIBE_OK) {
        return -1;
    }
    transcribe_langid_candidate top;
    transcribe_langid_candidate_init(&top);
    if (transcribe_langid_get_candidate(l.session, 0, &top) != TRANSCRIBE_OK || top.code == nullptr) {
        return -1;
    }
    for (size_t i = 0; i < labels.size(); ++i) {
        if (labels[i] == top.index) {
            return position[i];
        }
    }
    return -1;
}

JNI(void, langidClose)(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<LangId *>(handle);
}
