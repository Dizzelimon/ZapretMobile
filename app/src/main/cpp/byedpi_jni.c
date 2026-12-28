#include <jni.h>
#include <errno.h>
#include <android/log.h>
#include <pthread.h>
#include <stdatomic.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/socket.h>
#include <arpa/inet.h>

#include "params.h"
#include "proxy.h"
#include "error.h"

#ifdef BYEDPI_JNI_CLASS_TESTER
#define LOG_TAG "ciadpi-test"
#define JNI_FN(name) Java_com_zapretmobile_app_nativebridge_ByeDpiTesterNative_##name
#else
#define LOG_TAG "ciadpi"
#define JNI_FN(name) Java_com_zapretmobile_app_nativebridge_ByeDpiNative_##name
#endif

/* Exported from main.c */
extern int parse_args(int argc, char **argv);
extern int init(void);
extern void byedpi_reset_state(void);

/* Exported from proxy.c */
extern int server_fd;

static pthread_mutex_t g_state_mutex = PTHREAD_MUTEX_INITIALIZER;
static atomic_int g_running = 0;
static atomic_int g_stop_requested = 0;
static atomic_int g_listen_fd = -1;

/* Thread-safe ring buffer for live UI log streaming */
#define LOG_RING_CAP 256
#define LOG_LINE_MAX 320

static pthread_mutex_t g_log_mutex = PTHREAD_MUTEX_INITIALIZER;
static char g_log_ring[LOG_RING_CAP][LOG_LINE_MAX];
static int g_log_head = 0;
static int g_log_count = 0;

static void log_message(int prio, const char *fmt, va_list ap) {
    char msg[LOG_LINE_MAX];
    int n = vsnprintf(msg, sizeof(msg), fmt, ap);
    if (n <= 0) return;

    /* Strip trailing newlines */
    size_t len = strlen(msg);
    while (len > 0 && (msg[len - 1] == '\n' || msg[len - 1] == '\r')) {
        msg[--len] = '\0';
    }
    if (len == 0) return;

    __android_log_print(prio, LOG_TAG, "%s", msg);

    const char *prefix = (prio == ANDROID_LOG_ERROR) ? "[E] " :
                         (prio == ANDROID_LOG_INFO) ? "[I] " : "[D] ";

    pthread_mutex_lock(&g_log_mutex);
    int idx;
    if (g_log_count < LOG_RING_CAP) {
        idx = (g_log_head + g_log_count) % LOG_RING_CAP;
        g_log_count++;
    } else {
        idx = g_log_head;
        g_log_head = (g_log_head + 1) % LOG_RING_CAP;
    }
    snprintf(g_log_ring[idx], LOG_LINE_MAX, "%s%s", prefix, msg);
    pthread_mutex_unlock(&g_log_mutex);
}

/* The caller may inspect EAGAIN immediately after logging a short write. */
void byedpi_log_emit(int prio, const char *fmt, ...) {
    int saved_errno = errno;
    va_list ap;
    va_start(ap, fmt);
    log_message(prio, fmt, ap);
    va_end(ap);
    errno = saved_errno;
}

static void free_c_args(int argc, char **argv) {
    if (!argv) return;
    for (int i = 0; i < argc; i++) {
        free(argv[i]);
    }
    free(argv);
}

JNIEXPORT jint JNICALL
JNI_FN(nativeStart)(JNIEnv *env, jobject thiz, jobjectArray jargs) {
    (void)thiz;

    pthread_mutex_lock(&g_state_mutex);
    if (atomic_load_explicit(&g_running, memory_order_acquire)) {
        pthread_mutex_unlock(&g_state_mutex);
        byedpi_log_emit(ANDROID_LOG_ERROR, "ciadpi already running");
        return -10;
    }

    jsize arg_count = jargs ? (*env)->GetArrayLength(env, jargs) : 0;
    int argc = (int)arg_count + 1;
    char **argv = (char **)calloc((size_t)argc + 1, sizeof(char *));
    if (!argv) {
        pthread_mutex_unlock(&g_state_mutex);
        return -11;
    }
    argv[0] = strdup("ciadpi");
    if (!argv[0]) {
        free(argv);
        pthread_mutex_unlock(&g_state_mutex);
        return -11;
    }

    for (jsize i = 0; i < arg_count; i++) {
        jstring jstr = (jstring)(*env)->GetObjectArrayElement(env, jargs, i);
        if (!jstr) {
            argv[i + 1] = strdup("");
        } else {
            const char *utf = (*env)->GetStringUTFChars(env, jstr, NULL);
            argv[i + 1] = strdup(utf ? utf : "");
            if (utf) {
                (*env)->ReleaseStringUTFChars(env, jstr, utf);
            }
            (*env)->DeleteLocalRef(env, jstr);
        }
        if (!argv[i + 1]) {
            free_c_args(argc, argv);
            pthread_mutex_unlock(&g_state_mutex);
            return -11;
        }
    }

#ifdef SIGPIPE
    signal(SIGPIPE, SIG_IGN);
#endif

    byedpi_reset_state();
    atomic_store_explicit(&g_stop_requested, 0, memory_order_release);
    atomic_store_explicit(&g_listen_fd, -1, memory_order_release);

    int status = parse_args(argc, argv);
    if (status != 0) {
        byedpi_log_emit(ANDROID_LOG_ERROR, "parse_args failed (code=%d)", status);
        byedpi_reset_state();
        free_c_args(argc, argv);
        pthread_mutex_unlock(&g_state_mutex);
        return -1;
    }

    if (init() < 0) {
        byedpi_log_emit(ANDROID_LOG_ERROR, "init() failed");
        byedpi_reset_state();
        free_c_args(argc, argv);
        pthread_mutex_unlock(&g_state_mutex);
        return -2;
    }

    int fd = listen_socket(&params.laddr);
    if (fd < 0) {
        byedpi_log_emit(ANDROID_LOG_ERROR, "listen_socket failed on %s:%d",
                        straddr(params.laddr).s, ntohs(params.laddr.in.sin_port));
        byedpi_reset_state();
        free_c_args(argc, argv);
        pthread_mutex_unlock(&g_state_mutex);
        return -3;
    }

    byedpi_log_emit(ANDROID_LOG_INFO, "Listening on %s:%d (groups=%d, udp=%d, ipv6=%d)",
                    straddr(params.laddr).s, ntohs(params.laddr.in.sin_port),
                    params.dp_n, (int)params.udp, (int)params.ipv6);

    atomic_store_explicit(&g_listen_fd, fd, memory_order_release);
    atomic_store_explicit(&g_running, 1, memory_order_release);

    /* Release state lock before blocking in event loop so nativeStop() can run concurrently */
    pthread_mutex_unlock(&g_state_mutex);

    int ret = 0;
    if (atomic_load_explicit(&g_stop_requested, memory_order_acquire)) {
        close(fd);
    } else {
        ret = start_event_loop(fd);
    }

    pthread_mutex_lock(&g_state_mutex);
    atomic_store_explicit(&g_listen_fd, -1, memory_order_release);
    server_fd = -1;
    byedpi_reset_state();
    free_c_args(argc, argv);
    atomic_store_explicit(&g_running, 0, memory_order_release);
    atomic_store_explicit(&g_stop_requested, 0, memory_order_release);
    pthread_mutex_unlock(&g_state_mutex);

    byedpi_log_emit(ANDROID_LOG_INFO, "ciadpi stopped (ret=%d)", ret);
    return ret;
}

JNIEXPORT jboolean JNICALL
JNI_FN(nativeStop)(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;

    atomic_store_explicit(&g_stop_requested, 1, memory_order_release);
    int fd = atomic_load_explicit(&g_listen_fd, memory_order_acquire);
    if (fd >= 0) {
        shutdown(fd, SHUT_RDWR);
        return JNI_TRUE;
    }
    return atomic_load_explicit(&g_running, memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
JNI_FN(nativeIsRunning)(JNIEnv *env, jobject thiz) {
    (void)env;
    (void)thiz;
    return atomic_load_explicit(&g_running, memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL
JNI_FN(nativeDrainLogs)(JNIEnv *env, jobject thiz) {
    (void)thiz;

    char local_copy[LOG_RING_CAP][LOG_LINE_MAX];
    int count = 0;

    pthread_mutex_lock(&g_log_mutex);
    count = g_log_count;
    for (int i = 0; i < count; i++) {
        int idx = (g_log_head + i) % LOG_RING_CAP;
        memcpy(local_copy[i], g_log_ring[idx], LOG_LINE_MAX);
    }
    g_log_head = 0;
    g_log_count = 0;
    pthread_mutex_unlock(&g_log_mutex);

    jclass str_cls = (*env)->FindClass(env, "java/lang/String");
    if (!str_cls) return NULL;
    jobjectArray arr = (*env)->NewObjectArray(env, count, str_cls, NULL);
    if (!arr) {
        (*env)->DeleteLocalRef(env, str_cls);
        return NULL;
    }
    for (int i = 0; i < count; i++) {
        jstring s = (*env)->NewStringUTF(env, local_copy[i]);
        if (s) {
            (*env)->SetObjectArrayElement(env, arr, i, s);
            (*env)->DeleteLocalRef(env, s);
        }
    }
    (*env)->DeleteLocalRef(env, str_cls);
    return arr;
}
