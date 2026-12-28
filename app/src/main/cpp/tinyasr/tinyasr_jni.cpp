#include <jni.h>
#include <sched.h>

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "tinyasr.h"
#include "tinylid.h"

#define TINYASR_JNI(ret, name) \
    extern "C" JNIEXPORT ret JNICALL Java_com_wmods_wppenhacer_xposed_utils_tinyasr_TinyAsrNative_##name

namespace {

constexpr int kMaxThreads = 4;

void throwState(JNIEnv *env, const std::string &message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) env->ThrowNew(type, message.c_str());
}

std::string toString(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<uint8_t> readFile(const std::string &path) {
    std::ifstream in(path, std::ios::binary);
    return {std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>()};
}

// Pins the calling thread to the fastest cores and returns how many threads to use (see tinyasr.h)
int pinToBigCores() {
    int capacity[CPU_SETSIZE];
    int count = 0, best = 0, big = 0;
    for (; count < CPU_SETSIZE; count++) {
        const std::string path =
            "/sys/devices/system/cpu/cpu" + std::to_string(count) + "/cpu_capacity";
        FILE *file = fopen(path.c_str(), "r");
        if (file == nullptr) break;
        if (fscanf(file, "%d", &capacity[count]) != 1) capacity[count] = 0;
        fclose(file);
        best = std::max(best, capacity[count]);
    }
    if (best <= 0) return 1;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < count; i++) {
        if (capacity[i] * 10 >= best * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (sched_setaffinity(0, sizeof set, &set) != 0) return 1;
    return std::min(big, kMaxThreads);
}

}  // namespace

TINYASR_JNI(jlong, loadModel)(JNIEnv *env, jobject, jstring asrPath, jstring vadPath) {
    const std::string asr = toString(env, asrPath);
    const std::string vad = toString(env, vadPath);
    char error[512] = "";
    tinyasr_models *models = tinyasr_load_file(asr.c_str(), vad.c_str(), error, sizeof error);
    if (models == nullptr) {
        throwState(env, error);
        return 0;
    }
    tinyasr_set_threads(models, pinToBigCores());
    return reinterpret_cast<jlong>(models);
}

TINYASR_JNI(void, freeModel)(JNIEnv *, jobject, jlong model) {
    tinyasr_free(reinterpret_cast<tinyasr_models *>(model));
}

// Language code spoken in the audio, among the comma-separated candidates; null when there is no speech
TINYASR_JNI(jstring, detectLanguage)
(JNIEnv *env, jobject, jstring lidPath, jstring vadPath, jfloatArray pcm, jint length,
 jstring candidates) {
    if (length < 0 || length > env->GetArrayLength(pcm)) {
        throwState(env, "invalid audio length");
        return nullptr;
    }
    const std::vector<uint8_t> lid = readFile(toString(env, lidPath));
    const std::vector<uint8_t> vad = readFile(toString(env, vadPath));
    TinylidModel *model = tinylid_load(lid.data(), lid.size());
    if (model == nullptr || tinylid_set_vad(model, vad.data(), vad.size()) != 0) {
        tinylid_free(model);
        throwState(env, "invalid language detection model");
        return nullptr;
    }
    std::vector<float> audio(length);
    env->GetFloatArrayRegion(pcm, 0, length, audio.data());
    char language[64] = "";
    const int32_t found = tinylid_detect(model, audio.data(), audio.size(),
                                         toString(env, candidates).c_str(), language,
                                         sizeof language, nullptr);
    tinylid_free(model);
    return found == 1 ? env->NewStringUTF(language) : nullptr;
}

TINYASR_JNI(jlong, openFile)(JNIEnv *env, jobject, jlong model, jstring language) {
    char error[512] = "";
    tinyasr_file *file = tinyasr_file_new(reinterpret_cast<tinyasr_models *>(model),
                                          toString(env, language).c_str(), 0, error, sizeof error);
    if (file == nullptr) throwState(env, error);
    return reinterpret_cast<jlong>(file);
}

TINYASR_JNI(void, push)(JNIEnv *env, jobject, jlong file, jfloatArray pcm, jint length) {
    if (length < 0 || length > env->GetArrayLength(pcm)) {
        throwState(env, "invalid audio length");
        return;
    }
    std::vector<float> audio(length);
    env->GetFloatArrayRegion(pcm, 0, length, audio.data());
    tinyasr_file_push(reinterpret_cast<tinyasr_file *>(file), audio.data(), audio.size());
}

TINYASR_JNI(void, finish)(JNIEnv *, jobject, jlong file) {
    tinyasr_file_finish(reinterpret_cast<tinyasr_file *>(file));
}

// UTF-8 JSON array of words, or null when more audio is needed (or, after finish, at the end).
// Bytes and not a String: NewStringUTF takes modified UTF-8.
TINYASR_JNI(jbyteArray, next)(JNIEnv *env, jobject, jlong file) {
    const char *json = tinyasr_file_next(reinterpret_cast<tinyasr_file *>(file));
    if (json == nullptr) return nullptr;
    const jsize size = static_cast<jsize>(std::char_traits<char>::length(json));
    jbyteArray result = env->NewByteArray(size);
    if (result != nullptr) {
        env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte *>(json));
    }
    return result;
}

TINYASR_JNI(void, closeFile)(JNIEnv *, jobject, jlong file) {
    tinyasr_file_free(reinterpret_cast<tinyasr_file *>(file));
}
