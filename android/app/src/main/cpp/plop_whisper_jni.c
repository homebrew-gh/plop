#include <jni.h>
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <android/log.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include "whisper.h"

#define TAG "PlopWhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

static size_t asset_read(void *ctx, void *output, size_t read_size) {
    int n = AAsset_read((AAsset *) ctx, output, read_size);
    return n > 0 ? (size_t) n : 0;
}

static bool asset_is_eof(void *ctx) {
    return AAsset_getRemainingLength64((AAsset *) ctx) <= 0;
}

static void asset_close(void *ctx) {
    AAsset_close((AAsset *) ctx);
}

JNIEXPORT jlong JNICALL
Java_com_plop_app_voice_WhisperNative_nativeInitFromAsset(
        JNIEnv *env,
        jobject thiz,
        jobject asset_manager,
        jstring asset_path_str
) {
    (void) thiz;
    const char *asset_path = (*env)->GetStringUTFChars(env, asset_path_str, NULL);
    if (!asset_path) return 0L;

    AAssetManager *mgr = AAssetManager_fromJava(env, asset_manager);
    AAsset *asset = mgr ? AAssetManager_open(mgr, asset_path, AASSET_MODE_STREAMING) : NULL;
    if (!asset) {
        LOGW("Failed to open model asset '%s'", asset_path);
        (*env)->ReleaseStringUTFChars(env, asset_path_str, asset_path);
        return 0L;
    }

    LOGI("Initializing whisper.cpp from asset '%s'", asset_path);
    (*env)->ReleaseStringUTFChars(env, asset_path_str, asset_path);

    struct whisper_model_loader loader = {
            .context = asset,
            .read = &asset_read,
            .eof = &asset_is_eof,
            .close = &asset_close,
    };

    struct whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    struct whisper_context *ctx = whisper_init_with_params(&loader, cparams);
    return (jlong) ctx;
}

JNIEXPORT void JNICALL
Java_com_plop_app_voice_WhisperNative_nativeFree(
        JNIEnv *env,
        jobject thiz,
        jlong context_ptr
) {
    (void) env;
    (void) thiz;
    if (context_ptr != 0L) {
        whisper_free((struct whisper_context *) context_ptr);
    }
}

JNIEXPORT jstring JNICALL
Java_com_plop_app_voice_WhisperNative_nativeTranscribe(
        JNIEnv *env,
        jobject thiz,
        jlong context_ptr,
        jint num_threads,
        jfloatArray audio_data
) {
    (void) thiz;
    if (context_ptr == 0L || audio_data == NULL) {
        return (*env)->NewStringUTF(env, "");
    }

    struct whisper_context *ctx = (struct whisper_context *) context_ptr;
    jsize audio_len = (*env)->GetArrayLength(env, audio_data);
    if (audio_len <= 0) {
        return (*env)->NewStringUTF(env, "");
    }

    jfloat *samples = (*env)->GetFloatArrayElements(env, audio_data, NULL);
    if (!samples) {
        return (*env)->NewStringUTF(env, "");
    }

    struct whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.translate = false;
    params.language = "en";
    params.n_threads = num_threads > 0 ? num_threads : 2;
    params.offset_ms = 0;
    params.no_context = true;
    params.single_segment = false;
    params.suppress_blank = true;

    int rc = whisper_full(ctx, params, samples, (int) audio_len);
    (*env)->ReleaseFloatArrayElements(env, audio_data, samples, JNI_ABORT);

    if (rc != 0) {
        LOGW("whisper_full failed with code %d", rc);
        return (*env)->NewStringUTF(env, "");
    }

    int n_segments = whisper_full_n_segments(ctx);
    size_t cap = 256;
    size_t len = 0;
    char *out = (char *) malloc(cap);
    if (!out) {
        return (*env)->NewStringUTF(env, "");
    }
    out[0] = '\0';

    for (int i = 0; i < n_segments; i++) {
        const char *seg = whisper_full_get_segment_text(ctx, i);
        if (!seg) continue;
        size_t slen = strlen(seg);
        if (slen == 0) continue;
        if (len + slen + 2 > cap) {
            while (len + slen + 2 > cap) cap *= 2;
            char *next = (char *) realloc(out, cap);
            if (!next) break;
            out = next;
        }
        memcpy(out + len, seg, slen);
        len += slen;
        out[len] = '\0';
    }

    jstring result = (*env)->NewStringUTF(env, out);
    free(out);
    return result;
}
