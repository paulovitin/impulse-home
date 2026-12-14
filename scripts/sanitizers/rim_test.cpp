#include <algorithm>
#include <array>
#include <cstdio>
#include <cstdlib>
#include <thread>
#include <vector>

#include <jni.h>
#include <draco/compression/encode.h>
#include <draco/mesh/triangle_soup_mesh_builder.h>

extern "C" JNIEXPORT jboolean JNICALL Java_com_havalh6_viewer_NativeRimDraco_extract(
        JNIEnv*, jclass, jobject, jint, jfloatArray, jintArray);

static void check(bool ok, const char* message) {
    if (!ok) {
        std::fprintf(stderr, "%s\n", message);
        std::abort();
    }
}

// Exercise the real JNI entry point with only the six JNI calls it uses.
// Each caller owns its arrays, while concurrent callers share the input bytes.
struct Call : JNIEnv {
    JNINativeInterface_ api{};
    _jobject buffer;
    _jfloatArray xyz;
    _jintArray faces;
    const std::vector<char>& bytes;
    std::vector<jfloat> positions;
    std::vector<jint> indices;

    Call(const std::vector<char>& data, int triangles)
        : bytes(data), positions(9 * triangles, -1), indices(3 * triangles, -1) {
        functions = &api;
        api.GetDirectBufferAddress = [](JNIEnv* e, jobject b) -> void* {
            auto& c = *static_cast<Call*>(e);
            return b == &c.buffer ? const_cast<char*>(c.bytes.data()) : nullptr;
        };
        api.GetDirectBufferCapacity = [](JNIEnv* e, jobject) -> jlong {
            return static_cast<Call*>(e)->bytes.size();
        };
        api.GetArrayLength = [](JNIEnv* e, jarray a) -> jsize {
            auto& c = *static_cast<Call*>(e);
            return a == &c.xyz ? c.positions.size() : c.indices.size();
        };
        api.SetFloatArrayRegion = [](JNIEnv* e, jfloatArray a, jsize start, jsize n, const jfloat* p) {
            auto& c = *static_cast<Call*>(e);
            check(a == &c.xyz && start >= 0 && n > 0 && size_t(start + n) <= c.positions.size(), "position bounds");
            std::copy_n(p, n, c.positions.begin() + start);
        };
        api.SetIntArrayRegion = [](JNIEnv* e, jintArray a, jsize start, jsize n, const jint* p) {
            auto& c = *static_cast<Call*>(e);
            check(a == &c.faces && start >= 0 && n > 0 && size_t(start + n) <= c.indices.size(), "index bounds");
            std::copy_n(p, n, c.indices.begin() + start);
        };
        api.ExceptionCheck = [](JNIEnv*) -> jboolean { return JNI_FALSE; };
    }

    bool extract(int id) {
        return Java_com_havalh6_viewer_NativeRimDraco_extract(this, nullptr, &buffer, id, &xyz, &faces);
    }
};

static std::vector<char> encode(int count) {
    draco::TriangleSoupMeshBuilder builder;
    builder.Start(count);
    int pos = builder.AddAttribute(draco::GeometryAttribute::POSITION, 3, draco::DT_FLOAT32);
    for (int i = 0; i < count; i++) {
        float a[] = {float(i), 0, 0}, b[] = {float(i), 1, 0}, c[] = {float(i), 0, 1};
        builder.SetAttributeValuesForFace(pos, draco::FaceIndex(i), a, b, c);
    }
    auto mesh = builder.Finalize();
    check(mesh != nullptr, "mesh creation failed");
    draco::Encoder encoder;
    encoder.SetEncodingMethod(draco::MESH_SEQUENTIAL_ENCODING);
    draco::EncoderBuffer out;
    check(encoder.EncodeMeshToBuffer(*mesh, &out).ok(), "mesh encoding failed");
    return {out.data(), out.data() + out.size()};
}

static void verify(const std::vector<char>& bytes, int count) {
    Call call(bytes, count);
    check(call.extract(0), "round trip failed");
    std::vector<bool> seen(count);
    for (int i = 0; i < count; i++) {
        int face = -1;
        std::array<bool, 3> corners{};
        for (int k = 0; k < 3; k++) {
            int index = call.indices.at(3 * i + k);
            check(index >= 0 && index < 3 * count, "invalid index");
            const float* p = &call.positions.at(3 * index);
            if (!k) face = int(p[0]);
            check(face >= 0 && face < count && p[0] == face, "mixed faces");
            check((p[1] == 0 || p[1] == 1) && (p[2] == 0 || p[2] == 1) && p[1] + p[2] <= 1, "bad corner");
            corners.at(int(p[1] + 2 * p[2])) = true;
        }
        check(!seen[face] && corners[0] && corners[1] && corners[2], "lost or duplicate triangle");
        seen[face] = true;
    }
}

int main() {
    // Cross the 1,024-element block boundary in both the vertex and face loops.
    for (int count : {1, 341, 342, 1023, 1024, 1025}) {
        const auto bytes = encode(count);
        check(!Call(bytes, count + 1).extract(0), "accepted mismatched array sizes");
        check(!Call(bytes, count).extract(1), "accepted absent attribute");
        std::vector<std::thread> workers;
        for (int i = 0; i < 4; i++) workers.emplace_back([&] { verify(bytes, count); });
        for (auto& worker : workers) worker.join();
    }
    std::puts("24 concurrent round trips and 12 rejected inputs passed");
}
