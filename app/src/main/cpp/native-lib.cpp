#include <jni.h>
#include <cstddef>
#include <cstdint>
#include <string>

namespace {

constexpr uint8_t kMask[4] = {0x3C, 0x7A, 0x55, 0xA9};

std::string decodeXor(const uint8_t* data, std::size_t len) {
    std::string out(len, '\0');
    for (std::size_t i = 0; i < len; ++i) {
        out[i] = static_cast<char>(data[i] ^ kMask[i & 3]);
    }
    return out;
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_vineyard_editoraPRO_app_security_NativeBridge_nativeGetContactEndpoint(
        JNIEnv* env,
        jobject /* this */) {
    // Encoded Formspree endpoint
    static constexpr uint8_t kData[] = {
        0x54, 0x0E, 0x21, 0xD9,
        0x4F, 0x40, 0x7A, 0x86,
        0x5A, 0x15, 0x27, 0xC4,
        0x4F, 0x0A, 0x27, 0xCC,
        0x59, 0x54, 0x3C, 0xC6,
        0x13, 0x1C, 0x7A, 0xD1,
        0x45, 0x00, 0x30, 0xC7,
        0x50, 0x1B, 0x3A
    };
    std::string decoded = decodeXor(kData, sizeof(kData));
    return env->NewStringUTF(decoded.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vineyard_editoraPRO_app_security_NativeBridge_nativeGetAdMobBannerUnitId(
        JNIEnv* env,
        jobject /* this */) {
    // Encoded AdMob Banner Unit ID: "ca-app-pub-2223803405403727/2824007137"
    static constexpr uint8_t kBannerData[] = {
        0x5F, 0x1B, 0x78, 0xC8,
        0x4C, 0x0A, 0x78, 0xD9,
        0x49, 0x18, 0x78, 0x9B,
        0x0E, 0x48, 0x66, 0x91,
        0x0C, 0x49, 0x61, 0x99,
        0x09, 0x4E, 0x65, 0x9A,
        0x0B, 0x48, 0x62, 0x86,
        0x0E, 0x42, 0x67, 0x9D,
        0x0C, 0x4A, 0x62, 0x98,
        0x0F, 0x4D
    };
    std::string decoded = decodeXor(kBannerData, sizeof(kBannerData));
    return env->NewStringUTF(decoded.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_vineyard_editoraPRO_app_security_NativeBridge_nativeGetAdMobRewardedUnitId(
        JNIEnv* env,
        jobject /* this */) {
    // Encoded AdMob Rewarded Unit ID: "ca-app-pub-2223803405403727/1409311129"
    static constexpr uint8_t kRewardedData[] = {
        0x5F, 0x1B, 0x78, 0xC8,
        0x4C, 0x0A, 0x78, 0xD9,
        0x49, 0x18, 0x78, 0x9B,
        0x0E, 0x48, 0x66, 0x91,
        0x0C, 0x49, 0x61, 0x99,
        0x09, 0x4E, 0x65, 0x9A,
        0x0B, 0x48, 0x62, 0x86,
        0x0D, 0x4E, 0x65, 0x90,
        0x0F, 0x4B, 0x64, 0x98,
        0x0E, 0x43
    };
    std::string decoded = decodeXor(kRewardedData, sizeof(kRewardedData));
    return env->NewStringUTF(decoded.c_str());
}