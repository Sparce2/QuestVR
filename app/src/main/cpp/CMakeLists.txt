cmake_minimum_required(VERSION 3.22.1)
project(questvr_alvr)

# Biblioteca do cliente ALVR, compilada pelo GitHub Actions (ver apk.yml).
set(ALVR_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../alvr)
add_library(alvr_client_core SHARED IMPORTED)
set_target_properties(alvr_client_core PROPERTIES
    IMPORTED_LOCATION ${ALVR_DIR}/${ANDROID_ABI}/libalvr_client_core.so
    # A biblioteca do Rust não tem SONAME: sem isto o CMake grava o caminho completo
    # da máquina de compilação, e o celular não consegue carregá-la.
    IMPORTED_NO_SONAME TRUE)

add_library(questvr_alvr SHARED alvr_jni.cpp)
target_include_directories(questvr_alvr PRIVATE ${ALVR_DIR}/include)
target_link_libraries(questvr_alvr alvr_client_core EGL GLESv3 android log)
