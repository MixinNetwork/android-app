#include <jni.h>
#include <android/bitmap.h>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>
#include <sys/stat.h>
#include <vector>
#include "tlottie.h"

namespace {

constexpr size_t kMaxLottieFileBytes = 16u * 1024u * 1024u;
constexpr float kDefaultCurveTolerance = 0.125f;

struct LottieInfo {
    TLottieInstance *instance = nullptr;
    uint32_t frameCount = 0;
    float frameRate = 0.0f;
    uint32_t width = 0;
    uint32_t height = 0;
    std::mutex renderMutex;
    std::vector<uint32_t> strideScratch;

    ~LottieInfo() {
        if (instance != nullptr) {
            tlottie_drop(instance);
            instance = nullptr;
        }
    }
};

uint32_t mapFitzModifier(jint fitzModifier) {
    switch (fitzModifier) {
        case 12:
            return TLOTTIE_FITZ_TYPE_12;
        case 3:
            return TLOTTIE_FITZ_TYPE_3;
        case 4:
            return TLOTTIE_FITZ_TYPE_4;
        case 5:
            return TLOTTIE_FITZ_TYPE_5;
        case 6:
            return TLOTTIE_FITZ_TYPE_6;
        default:
            return TLOTTIE_FITZ_NONE;
    }
}

std::vector<TLottieColorReplacement> extractColorReplacements(JNIEnv *env, jintArray colorReplacement) {
    std::vector<TLottieColorReplacement> result;
    if (colorReplacement == nullptr) {
        return result;
    }
    jsize len = env->GetArrayLength(colorReplacement);
    if (len < 2) {
        return result;
    }
    jint *arr = env->GetIntArrayElements(colorReplacement, nullptr);
    if (arr == nullptr) {
        return result;
    }
    size_t count = static_cast<size_t>(len / 2);
    result.reserve(count);
    for (size_t i = 0; i < count; ++i) {
        TLottieColorReplacement item;
        item.source_color = static_cast<uint32_t>(arr[i * 2]);
        item.target_color = static_cast<uint32_t>(arr[i * 2 + 1]);
        result.push_back(item);
    }
    env->ReleaseIntArrayElements(colorReplacement, arr, JNI_ABORT);
    return result;
}

bool readFileBytes(const char *path, std::vector<uint8_t> &out) {
    if (path == nullptr || path[0] == '\0') {
        return false;
    }
    FILE *fp = fopen(path, "rb");
    if (fp == nullptr) {
        return false;
    }
    struct stat st {};
    if (fstat(fileno(fp), &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0 ||
        static_cast<uint64_t>(st.st_size) > kMaxLottieFileBytes) {
        fclose(fp);
        return false;
    }
    const size_t size = static_cast<size_t>(st.st_size);
    out.resize(size);
    size_t totalRead = 0;
    while (totalRead < size) {
        size_t n = fread(out.data() + totalRead, 1, size - totalRead, fp);
        if (n == 0) {
            fclose(fp);
            out.clear();
            return false;
        }
        totalRead += n;
    }
    fclose(fp);
    return true;
}

LottieInfo *createInfo(
        const uint8_t *jsonPtr,
        size_t jsonLen,
        uint32_t fitzModifier,
        const std::vector<TLottieColorReplacement> &colorReplacements) {
    if (jsonPtr == nullptr || jsonLen == 0) {
        return nullptr;
    }
    TLottieInstance *instance = tlottie_new_with_options(
            jsonPtr,
            jsonLen,
            fitzModifier,
            nullptr,
            0,
            colorReplacements.empty() ? nullptr : colorReplacements.data(),
            colorReplacements.size(),
            TLOTTIE_CHANNEL_RGBA);
    if (instance == nullptr) {
        return nullptr;
    }
    auto *info = new LottieInfo();
    info->instance = instance;
    info->frameCount = tlottie_frame_count(instance);
    info->frameRate = tlottie_frame_rate(instance);
    info->width = tlottie_width(instance);
    info->height = tlottie_height(instance);
    return info;
}

bool renderToBitmap(
        JNIEnv *env,
        LottieInfo *info,
        float frame,
        jobject bitmap,
        jint w,
        jint h,
        jboolean clear) {
    if (info == nullptr || info->instance == nullptr || bitmap == nullptr || w <= 0 || h <= 0) {
        return false;
    }
    AndroidBitmapInfo bmInfo {};
    if (AndroidBitmap_getInfo(env, bitmap, &bmInfo) < 0) {
        return false;
    }
    const uint32_t width = static_cast<uint32_t>(w);
    const uint32_t height = static_cast<uint32_t>(h);
    if (bmInfo.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        bmInfo.width < width ||
        bmInfo.height < height) {
        return false;
    }
    if (width > std::numeric_limits<size_t>::max() / height ||
        width > std::numeric_limits<uint32_t>::max() / 4u) {
        return false;
    }
    const size_t pixelCount = static_cast<size_t>(width) * static_cast<size_t>(height);
    const uint32_t rowBytes = width * 4u;
    if (bmInfo.stride < rowBytes) {
        return false;
    }

    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0 || pixels == nullptr) {
        return false;
    }

    int32_t status = TLOTTIE_ERROR_RENDER;
    {
        std::lock_guard<std::mutex> lock(info->renderMutex);
        const bool directStride =
                bmInfo.stride == rowBytes &&
                (reinterpret_cast<uintptr_t>(pixels) % alignof(uint32_t) == 0);
        if (directStride) {
            auto *out = static_cast<uint32_t *>(pixels);
            status = clear
                    ? tlottie_render(info->instance, frame, width, height, out, pixelCount, 1u)
                    : tlottie_render_with_options(
                            info->instance, frame, width, height, out, pixelCount, 1u, kDefaultCurveTolerance, 0u);
        } else {
            info->strideScratch.resize(pixelCount);
            auto *dstBytes = static_cast<uint8_t *>(pixels);
            if (!clear) {
                for (uint32_t y = 0; y < height; ++y) {
                    memcpy(
                            info->strideScratch.data() + static_cast<size_t>(y) * width,
                            dstBytes + static_cast<size_t>(y) * bmInfo.stride,
                            rowBytes);
                }
            }
            status = clear
                    ? tlottie_render(
                            info->instance, frame, width, height, info->strideScratch.data(), pixelCount, 1u)
                    : tlottie_render_with_options(
                            info->instance,
                            frame,
                            width,
                            height,
                            info->strideScratch.data(),
                            pixelCount,
                            1u,
                            kDefaultCurveTolerance,
                            0u);
            if (status == TLOTTIE_OK) {
                for (uint32_t y = 0; y < height; ++y) {
                    memcpy(
                            dstBytes + static_cast<size_t>(y) * bmInfo.stride,
                            info->strideScratch.data() + static_cast<size_t>(y) * width,
                            rowBytes);
                }
            }
        }
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return status == TLOTTIE_OK;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_create(
        JNIEnv *env,
        jclass /*clazz*/,
        jstring src,
        jstring json,
        jint /*w*/,
        jint /*h*/,
        jintArray data,
        jboolean /*precache*/,
        jintArray colorReplacement,
        jboolean /*limitFps*/,
        jint fitzModifier) {
    const std::vector<TLottieColorReplacement> colors = extractColorReplacements(env, colorReplacement);
    const uint32_t fitz = mapFitzModifier(fitzModifier);

    LottieInfo *info = nullptr;
    if (json != nullptr) {
        const char *jsonString = env->GetStringUTFChars(json, nullptr);
        if (jsonString != nullptr) {
            const jsize jsonLen = env->GetStringUTFLength(json);
            if (jsonLen > 0) {
                info = createInfo(
                        reinterpret_cast<const uint8_t *>(jsonString),
                        static_cast<size_t>(jsonLen),
                        fitz,
                        colors);
            }
            env->ReleaseStringUTFChars(json, jsonString);
        }
    } else if (src != nullptr) {
        const char *srcString = env->GetStringUTFChars(src, nullptr);
        if (srcString != nullptr) {
            std::vector<uint8_t> bytes;
            if (readFileBytes(srcString, bytes)) {
                info = createInfo(bytes.data(), bytes.size(), fitz, colors);
            }
            env->ReleaseStringUTFChars(src, srcString);
        }
    }

    if (info == nullptr) {
        return 0;
    }

    const int32_t fps = static_cast<int32_t>(std::lround(info->frameRate));
    if (info->frameCount == 0 || fps <= 0 || fps > 60 || info->frameCount > 600) {
        delete info;
        return 0;
    }

    if (data != nullptr && env->GetArrayLength(data) >= 3) {
        jint *dataArr = env->GetIntArrayElements(data, nullptr);
        if (dataArr != nullptr) {
            dataArr[0] = static_cast<jint>(info->frameCount);
            dataArr[1] = fps;
            dataArr[2] = 0;
            env->ReleaseIntArrayElements(data, dataArr, 0);
        }
    }
    return reinterpret_cast<jlong>(info);
}

JNIEXPORT jlong JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_createWithJson(
        JNIEnv *env,
        jclass /*clazz*/,
        jstring json,
        jstring /*name*/,
        jintArray data,
        jintArray colorReplacement) {
    if (json == nullptr) {
        return 0;
    }
    const std::vector<TLottieColorReplacement> colors = extractColorReplacements(env, colorReplacement);

    LottieInfo *info = nullptr;
    const char *jsonString = env->GetStringUTFChars(json, nullptr);
    if (jsonString != nullptr) {
        const jsize jsonLen = env->GetStringUTFLength(json);
        if (jsonLen > 0) {
            info = createInfo(
                    reinterpret_cast<const uint8_t *>(jsonString),
                    static_cast<size_t>(jsonLen),
                    TLOTTIE_FITZ_NONE,
                    colors);
        }
        env->ReleaseStringUTFChars(json, jsonString);
    }

    if (info == nullptr) {
        return 0;
    }

    const int32_t fps = static_cast<int32_t>(std::lround(info->frameRate));
    if (info->frameCount == 0 || fps <= 0) {
        delete info;
        return 0;
    }

    if (data != nullptr && env->GetArrayLength(data) >= 3) {
        jint *dataArr = env->GetIntArrayElements(data, nullptr);
        if (dataArr != nullptr) {
            dataArr[0] = static_cast<jint>(info->frameCount);
            dataArr[1] = fps;
            dataArr[2] = 0;
            env->ReleaseIntArrayElements(data, dataArr, 0);
        }
    }
    return reinterpret_cast<jlong>(info);
}

JNIEXPORT void JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_destroy(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong ptr) {
    if (!ptr) {
        return;
    }
    delete reinterpret_cast<LottieInfo *>(ptr);
}

JNIEXPORT void JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_setLayerColor(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong /*ptr*/,
        jstring /*layer*/,
        jint /*color*/) {
    // tlottie resolves layer color replacements at parse time; unused in Mixin.
}

JNIEXPORT void JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_replaceColors(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong /*ptr*/,
        jintArray /*colorReplacement*/) {
    // tlottie resolves color replacements at parse time; unused in Mixin.
}

JNIEXPORT jint JNICALL Java_one_mixin_android_widget_lottie_RLottieDrawable_getFrame(
        JNIEnv *env,
        jclass /*clazz*/,
        jlong ptr,
        jint frame,
        jobject bitmap,
        jint w,
        jint h,
        jint /*stride*/,
        jboolean clear) {
    if (!ptr || bitmap == nullptr) {
        return -1;
    }
    auto *info = reinterpret_cast<LottieInfo *>(ptr);
    if (!renderToBitmap(env, info, static_cast<float>(frame), bitmap, w, h, clear)) {
        return -1;
    }
    return frame;
}

JNIEXPORT jlong JNICALL Java_one_mixin_android_widget_lottie_TlottieNative_create(
        JNIEnv *env,
        jclass /*clazz*/,
        jbyteArray json,
        jfloatArray meta) {
    if (json == nullptr) {
        return 0;
    }
    const jsize len = env->GetArrayLength(json);
    if (len <= 0) {
        return 0;
    }
    jbyte *bytes = env->GetByteArrayElements(json, nullptr);
    if (bytes == nullptr) {
        return 0;
    }
    static const std::vector<TLottieColorReplacement> kNoColors;
    LottieInfo *info = createInfo(
            reinterpret_cast<const uint8_t *>(bytes),
            static_cast<size_t>(len),
            TLOTTIE_FITZ_NONE,
            kNoColors);
    env->ReleaseByteArrayElements(json, bytes, JNI_ABORT);

    if (info == nullptr) {
        return 0;
    }
    if (info->frameCount == 0 || !std::isfinite(info->frameRate) || info->frameRate <= 0.0f) {
        delete info;
        return 0;
    }

    if (meta != nullptr && env->GetArrayLength(meta) >= 4) {
        jfloat *metaArr = env->GetFloatArrayElements(meta, nullptr);
        if (metaArr != nullptr) {
            metaArr[0] = static_cast<jfloat>(info->frameCount);
            metaArr[1] = info->frameRate;
            metaArr[2] = static_cast<jfloat>(info->width);
            metaArr[3] = static_cast<jfloat>(info->height);
            env->ReleaseFloatArrayElements(meta, metaArr, 0);
        }
    }
    return reinterpret_cast<jlong>(info);
}

JNIEXPORT void JNICALL Java_one_mixin_android_widget_lottie_TlottieNative_destroy(
        JNIEnv * /*env*/,
        jclass /*clazz*/,
        jlong ptr) {
    if (!ptr) {
        return;
    }
    delete reinterpret_cast<LottieInfo *>(ptr);
}

JNIEXPORT jboolean JNICALL Java_one_mixin_android_widget_lottie_TlottieNative_renderFrame(
        JNIEnv *env,
        jclass /*clazz*/,
        jlong ptr,
        jfloat frame,
        jobject bitmap,
        jint w,
        jint h,
        jboolean clear) {
    if (!ptr || bitmap == nullptr) {
        return JNI_FALSE;
    }
    auto *info = reinterpret_cast<LottieInfo *>(ptr);
    return renderToBitmap(env, info, frame, bitmap, w, h, clear) ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
