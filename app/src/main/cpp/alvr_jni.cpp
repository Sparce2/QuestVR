// Ponte fina entre o QuestVR (Kotlin) e o cliente ALVR (MIT, github.com/alvr-org/ALVR).
// A lógica fica no Kotlin; aqui só há conversão de tipos.
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <string>
#include <vector>

#include "alvr_client_core.h"

namespace {
JavaVM *vm = nullptr;
jobject activityRef = nullptr;
GLuint lobbyTextures[2] = {0, 0};
GLuint streamTextures[2] = {0, 0};
uint32_t lobbyWidth = 0, lobbyHeight = 0;
// Pose com que o PC desenhou o último quadro, para corrigir a rotação.
AlvrViewParams frameViews[2] = {};
bool hasFrame = false;

// O ALVR (wgpu) cria um contexto OpenGL próprio, e as texturas vivem nele. Por isso a tela
// também precisa ser desenhada com esse contexto: um GLSurfaceView ficaria preto.
EGLDisplay display = EGL_NO_DISPLAY;
EGLContext context = EGL_NO_CONTEXT;
EGLConfig eglConfig = nullptr;
EGLSurface windowSurface = EGL_NO_SURFACE;
ANativeWindow *window = nullptr;

// O wgpu solta o contexto depois de cada operação: chame antes de qualquer comando GL.
void makeCurrent() {
    eglMakeCurrent(display, windowSurface, windowSurface, context);
}

std::string utf(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring readString(JNIEnv *env, uint64_t (*reader)(char *)) {
    std::vector<char> buffer(reader(nullptr) + 1, 0);
    reader(buffer.data());
    return env->NewStringUTF(buffer.data());
}

void makeTextures(GLuint *textures, uint32_t width, uint32_t height) {
    glGenTextures(2, textures);
    for (int i = 0; i < 2; i++) {
        glBindTexture(GL_TEXTURE_2D, textures[i]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    }
}

void deleteTextures(GLuint *textures) {
    if (textures[0]) glDeleteTextures(2, textures);
    textures[0] = textures[1] = 0;
}

jintArray textureArray(JNIEnv *env, const GLuint *textures) {
    jint values[2] = {(jint) textures[0], (jint) textures[1]};
    jintArray result = env->NewIntArray(2);
    env->SetIntArrayRegion(result, 0, 2, values);
    return result;
}

AlvrPose readPose(const float *v) {  // x y z w px py pz
    AlvrPose pose = {};
    pose.orientation = {v[0], v[1], v[2], v[3]};
    for (int i = 0; i < 3; i++) pose.position[i] = v[4 + i];
    return pose;
}
}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_example_questvr_AlvrNative_##name

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *javaVm, void *) {
    vm = javaVm;
    return JNI_VERSION_1_6;
}

JNI(void, initialize)(JNIEnv *env, jobject, jobject activity, jint width, jint height, jfloat refresh) {
    // Iniciar duas vezes sem destruir derruba o processo.
    if (activityRef) {
        alvr_destroy();
        env->DeleteGlobalRef(activityRef);
    }
    activityRef = env->NewGlobalRef(activity);
    alvr_initialize_logging();
    alvr_initialize_android_context((void *) vm, (void *) activityRef);
    float rates[1] = {refresh};
    AlvrClientCapabilities caps = {};
    caps.default_view_width = width;
    caps.default_view_height = height;
    caps.refresh_rates = rates;
    caps.refresh_rates_count = 1;
    caps.foveated_encoding = true;
    caps.encoder_high_profile = true;
    caps.preferred_encoding_gamma = 1.0f;
    alvr_initialize(caps);
}

JNI(void, destroy)(JNIEnv *env, jobject) {
    if (!activityRef) return;
    alvr_destroy_decoder();
    alvr_destroy();
    env->DeleteGlobalRef(activityRef);
    activityRef = nullptr;
}

JNI(void, resume)(JNIEnv *, jobject) { alvr_resume(); }
JNI(void, pause)(JNIEnv *, jobject) { alvr_pause(); }

// --- OpenGL (sempre na mesma thread de desenho) ---

JNI(void, createGraphics)(JNIEnv *, jobject, jint width, jint height) {
    alvr_initialize_opengl();  // deixa o contexto do ALVR ativo nesta thread
    display = eglGetCurrentDisplay();
    context = eglGetCurrentContext();
    EGLint id = 0, count = 0;
    eglQueryContext(display, context, EGL_CONFIG_ID, &id);
    const EGLint attributes[] = {EGL_CONFIG_ID, id, EGL_NONE};
    eglChooseConfig(display, attributes, &eglConfig, 1, &count);

    lobbyWidth = width;
    lobbyHeight = height;
    makeTextures(lobbyTextures, width, height);
    const uint32_t left = lobbyTextures[0], right = lobbyTextures[1];
    const uint32_t *swapchains[2] = {&left, &right};
    alvr_resume_opengl(width, height, swapchains, 1);
}

JNI(jboolean, attachWindow)(JNIEnv *env, jobject, jobject surface) {
    window = ANativeWindow_fromSurface(env, surface);
    if (!window) return false;
    EGLint format = 0;
    eglGetConfigAttrib(display, eglConfig, EGL_NATIVE_VISUAL_ID, &format);
    ANativeWindow_setBuffersGeometry(window, 0, 0, format);
    windowSurface = eglCreateWindowSurface(display, eglConfig, window, nullptr);
    if (windowSurface == EGL_NO_SURFACE) {
        __android_log_print(ANDROID_LOG_ERROR, "QuestVR", "eglCreateWindowSurface: 0x%x", eglGetError());
        ANativeWindow_release(window);
        window = nullptr;
        return false;
    }
    makeCurrent();
    return true;
}

JNI(void, detachWindow)(JNIEnv *, jobject) {
    if (display != EGL_NO_DISPLAY) eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (windowSurface != EGL_NO_SURFACE) eglDestroySurface(display, windowSurface);
    windowSurface = EGL_NO_SURFACE;
    if (window) ANativeWindow_release(window);
    window = nullptr;
}

JNI(void, bindContext)(JNIEnv *, jobject) { makeCurrent(); }

JNI(void, swap)(JNIEnv *, jobject) {
    if (windowSurface != EGL_NO_SURFACE) eglSwapBuffers(display, windowSurface);
}

JNI(void, destroyGraphics)(JNIEnv *, jobject) {
    alvr_destroy_decoder();
    alvr_pause_opengl();
    makeCurrent();
    deleteTextures(lobbyTextures);
    deleteTextures(streamTextures);
    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    alvr_destroy_opengl();
    context = EGL_NO_CONTEXT;
    hasFrame = false;
}

// Devolve {tipo, a, b, c, d} ou null se não há evento.
JNI(jintArray, pollEvent)(JNIEnv *env, jobject) {
    AlvrEvent event;
    if (!alvr_poll_event(&event)) return nullptr;
    jint values[5] = {0, 0, 0, 0, 0};
    switch (event.tag) {
        case ALVR_EVENT_HUD_MESSAGE_UPDATED:
            values[0] = 1;
            break;
        case ALVR_EVENT_STREAMING_STARTED:
            values[0] = 2;
            values[1] = (jint) event.STREAMING_STARTED.view_width;
            values[2] = (jint) event.STREAMING_STARTED.view_height;
            values[3] = (jint) event.STREAMING_STARTED.refresh_rate_hint;
            values[4] = event.STREAMING_STARTED.enable_foveated_encoding ? 1 : 0;
            break;
        case ALVR_EVENT_STREAMING_STOPPED:
            values[0] = 3;
            break;
        case ALVR_EVENT_DECODER_CONFIG:
            values[0] = 4;
            values[1] = (jint) event.DECODER_CONFIG.codec;
            break;
        default:
            break;
    }
    jintArray result = env->NewIntArray(5);
    env->SetIntArrayRegion(result, 0, 5, values);
    return result;
}

JNI(void, updateHud)(JNIEnv *, jobject) {
    std::vector<char> message(alvr_hud_message(nullptr) + 1, 0);
    alvr_hud_message(message.data());
    alvr_update_hud_message_opengl(message.data());
}

JNI(jstring, settingsJson)(JNIEnv *env, jobject) { return readString(env, alvr_get_settings_json); }

// foveation: {centerSizeX, centerSizeY, centerShiftX, centerShiftY, edgeRatioX, edgeRatioY} ou null
JNI(jintArray, startStream)(JNIEnv *env, jobject, jint width, jint height, jfloatArray foveation) {
    makeCurrent();
    deleteTextures(streamTextures);
    makeTextures(streamTextures, width, height);
    const uint32_t left = streamTextures[0], right = streamTextures[1];
    const uint32_t *swapchains[2] = {&left, &right};
    AlvrStreamConfig config = {};
    config.view_resolution_width = width;
    config.view_resolution_height = height;
    config.swapchain_textures = swapchains;
    config.swapchain_length = 1;
    if (foveation) {
        float f[6];
        env->GetFloatArrayRegion(foveation, 0, 6, f);
        config.enable_foveation = true;
        config.foveation_center_size_x = f[0];
        config.foveation_center_size_y = f[1];
        config.foveation_center_shift_x = f[2];
        config.foveation_center_shift_y = f[3];
        config.foveation_edge_ratio_x = f[4];
        config.foveation_edge_ratio_y = f[5];
    }
    alvr_start_stream_opengl(config);
    hasFrame = false;
    return textureArray(env, streamTextures);
}

JNI(jintArray, lobbyTextureIds)(JNIEnv *env, jobject) { return textureArray(env, lobbyTextures); }

JNI(void, stopStream)(JNIEnv *, jobject) {
    alvr_destroy_decoder();
    hasFrame = false;
    // O ALVR não tem "parar stream": recria o lobby, o que libera o renderizador.
    alvr_pause_opengl();
    makeCurrent();
    deleteTextures(streamTextures);
    const uint32_t left = lobbyTextures[0], right = lobbyTextures[1];
    const uint32_t *swapchains[2] = {&left, &right};
    alvr_resume_opengl(lobbyWidth, lobbyHeight, swapchains, 1);
}

JNI(void, createDecoder)(JNIEnv *env, jobject, jint codec, jfloat maxBuffering, jfloat historyWeight,
                         jboolean software, jobjectArray keys, jintArray types, jobjectArray values) {
    const jsize count = env->GetArrayLength(keys);
    std::vector<std::string> keyStore(count), textStore(count);
    std::vector<AlvrMediacodecOption> options(count);
    std::vector<jint> typeValues(count);
    if (count) env->GetIntArrayRegion(types, 0, count, typeValues.data());
    for (jsize i = 0; i < count; i++) {
        keyStore[i] = utf(env, (jstring) env->GetObjectArrayElement(keys, i));
        textStore[i] = utf(env, (jstring) env->GetObjectArrayElement(values, i));
    }
    for (jsize i = 0; i < count; i++) {
        options[i].key = keyStore[i].c_str();
        options[i].ty = static_cast<AlvrMediacodecPropType>(typeValues[i]);
        switch (typeValues[i]) {
            case 0: options[i].value.float_ = std::stof(textStore[i]); break;
            case 1: options[i].value.int32 = (int32_t) std::stol(textStore[i]); break;
            case 2: options[i].value.int64 = std::stoll(textStore[i]); break;
            default: options[i].value.string = textStore[i].c_str(); break;
        }
    }
    std::vector<char> nal(alvr_get_decoder_config(nullptr) + 1, 0);
    const uint64_t size = alvr_get_decoder_config(nal.data());

    AlvrDecoderConfig config = {};
    config.codec = static_cast<AlvrCodec>(codec);
    config.force_software_decoder = software;
    config.max_buffering_frames = maxBuffering;
    config.buffering_history_weight = historyWeight;
    config.options = options.data();
    config.options_count = count;
    config.config_buffer = reinterpret_cast<const uint8_t *>(nal.data());
    config.config_buffer_size = size;
    alvr_create_decoder(config);
}

// views: 2 x {left, right, up, down} em radianos
JNI(void, renderLobby)(JNIEnv *env, jobject, jfloatArray orientation, jfloatArray fov, jfloat ipd) {
    float q[4], f[4];
    env->GetFloatArrayRegion(orientation, 0, 4, q);
    env->GetFloatArrayRegion(fov, 0, 4, f);
    AlvrLobbyViewParams views[2] = {};
    for (int eye = 0; eye < 2; eye++) {
        const float x = (eye == 0 ? -0.5f : 0.5f) * ipd;
        views[eye].swapchain_index = 0;
        views[eye].pose.orientation = {q[0], q[1], q[2], q[3]};
        // Deslocamento do olho já girado junto com a cabeça.
        views[eye].pose.position[0] = x * (1 - 2 * (q[1] * q[1] + q[2] * q[2]));
        views[eye].pose.position[1] = 1.6f + x * 2 * (q[0] * q[1] + q[2] * q[3]);
        views[eye].pose.position[2] = x * 2 * (q[0] * q[2] - q[1] * q[3]);
        views[eye].fov = {f[0], f[1], f[2], f[3]};
    }
    alvr_render_lobby_opengl(views, true);
}

// Desenha o quadro mais novo (ou repete o último) girado para a pose atual.
// Devolve false enquanto nenhum quadro chegou.
JNI(jboolean, renderStream)(JNIEnv *env, jobject, jfloatArray orientation, jfloatArray fov) {
    float q[4], f[4];
    env->GetFloatArrayRegion(orientation, 0, 4, q);
    env->GetFloatArrayRegion(fov, 0, 4, f);
    uint64_t timestamp = 0;
    void *buffer = nullptr;
    const bool fresh = alvr_get_frame(&timestamp, &buffer);
    if (fresh) {
        alvr_report_compositor_start(timestamp, frameViews);
        hasFrame = true;
    }
    if (!hasFrame) return false;

    AlvrStreamViewParams views[2] = {};
    for (int eye = 0; eye < 2; eye++) {
        views[eye].swapchain_index = 0;
        views[eye].reprojection_rotation =
            alvr_rotation_delta(frameViews[eye].pose.orientation, {q[0], q[1], q[2], q[3]});
        views[eye].fov = {f[0], f[1], f[2], f[3]};
    }
    alvr_render_stream_opengl(fresh ? buffer : nullptr, views);
    if (fresh) alvr_report_submit(timestamp, 16000000);
    return true;
}

// --- Envio para o PC (qualquer thread) ---

JNI(jlong, pathId)(JNIEnv *env, jobject, jstring path) {
    return (jlong) alvr_path_string_to_id(utf(env, path).c_str());
}

JNI(void, sendViewParams)(JNIEnv *env, jobject, jfloatArray fov, jfloat ipd) {
    float f[4];
    env->GetFloatArrayRegion(fov, 0, 4, f);
    AlvrViewParams views[2] = {};
    for (int eye = 0; eye < 2; eye++) {
        views[eye].pose.orientation = {0, 0, 0, 1};
        views[eye].pose.position[0] = (eye == 0 ? -0.5f : 0.5f) * ipd;
        views[eye].fov = {f[0], f[1], f[2], f[3]};
    }
    alvr_send_view_params(views);
}

// poses: 7 floats por aparelho (x y z w px py pz)
JNI(void, sendTracking)(JNIEnv *env, jobject, jlong timestampNs, jlongArray ids, jfloatArray poses) {
    const jsize count = env->GetArrayLength(ids);
    std::vector<jlong> idValues(count);
    std::vector<float> values(count * 7);
    env->GetLongArrayRegion(ids, 0, count, idValues.data());
    env->GetFloatArrayRegion(poses, 0, count * 7, values.data());
    std::vector<AlvrDeviceMotion> motions(count);
    for (jsize i = 0; i < count; i++) {
        motions[i] = {};
        motions[i].device_id = (uint64_t) idValues[i];
        motions[i].pose = readPose(&values[i * 7]);
    }
    alvr_send_tracking((uint64_t) timestampNs, motions.data(), count, nullptr, nullptr);
}

JNI(void, sendButton)(JNIEnv *, jobject, jlong path, jboolean binary, jfloat value) {
    AlvrButtonValue button = {};
    if (binary) {
        button.tag = ALVR_BUTTON_VALUE_BINARY;
        button.binary = value > 0.5f;
    } else {
        button.tag = ALVR_BUTTON_VALUE_SCALAR;
        button.scalar = value;
    }
    alvr_send_button((uint64_t) path, button);
}

JNI(void, sendProfile)(JNIEnv *, jobject, jlong device, jlong profile) {
    alvr_send_active_interaction_profile((uint64_t) device, (uint64_t) profile);
}
