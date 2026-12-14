#include <algorithm>
#include <exception>
#include <jni.h>
#include <draco/compression/decode.h>
#include <draco/mesh/mesh.h>

// Only local wheel imports need CPU positions. Filament owns the render buffers.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_havalh6_viewer_NativeRimDraco_extract(
        JNIEnv* env, jclass, jobject buffer, jint id, jfloatArray xyz, jintArray indices) {
    const auto* bytes = static_cast<const char*>(env->GetDirectBufferAddress(buffer));
    const auto length = env->GetDirectBufferCapacity(buffer);
    if (!bytes || length <= 0 || id < 0) return JNI_FALSE;
    const auto vertexCount = env->GetArrayLength(xyz);
    const auto indexCount = env->GetArrayLength(indices);
    if (!vertexCount || vertexCount % 3 || !indexCount || indexCount % 3) return JNI_FALSE;
    try {
        draco::DecoderBuffer source;
        source.Init(bytes, static_cast<size_t>(length));
        draco::Decoder decoder;
        auto decoded = decoder.DecodeMeshFromBuffer(&source);
        if (!decoded.ok() || !decoded.value()) return JNI_FALSE;
        const auto& mesh = *decoded.value();
        if (mesh.num_points() != static_cast<uint32_t>(vertexCount / 3) ||
            mesh.num_faces() != static_cast<uint32_t>(indexCount / 3)) return JNI_FALSE;
        const auto* position = mesh.GetAttributeByUniqueId(static_cast<uint32_t>(id));
        if (!position || position->attribute_type() != draco::GeometryAttribute::POSITION ||
            position->num_components() != 3) return JNI_FALSE;

        // Transfer bounded chunks, without pinning Java arrays while traversing the mesh.
        constexpr int block = 1024;
        jfloat points[block * 3];
        jint triangles[block * 3];
        for (int start = 0; start < vertexCount / 3; start += block) {
            const int count = std::min(block, vertexCount / 3 - start);
            for (int i = 0; i < count; ++i) {
                auto index = position->mapped_index(draco::PointIndex(start + i));
                if (index.value() >= position->size() ||
                    !position->ConvertValue<float, 3>(index, points + 3 * i)) return JNI_FALSE;
            }
            env->SetFloatArrayRegion(xyz, start * 3, count * 3, points);
            if (env->ExceptionCheck()) return JNI_FALSE;
        }
        for (int start = 0; start < indexCount / 3; start += block) {
            const int count = std::min(block, indexCount / 3 - start);
            for (int i = 0; i < count; ++i) {
                const auto& face = mesh.face(draco::FaceIndex(start + i));
                for (int k = 0; k < 3; ++k) triangles[i * 3 + k] = static_cast<jint>(face[k].value());
            }
            env->SetIntArrayRegion(indices, start * 3, count * 3, triangles);
            if (env->ExceptionCheck()) return JNI_FALSE;
        }
        return JNI_TRUE;
    } catch (const std::exception&) {
        return JNI_FALSE;
    }
}
