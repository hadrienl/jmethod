# Auxiliaire de connexion ENT de l'app ordinateur (Windows) : voir ../README.md.
#   cmake -S . -B build -A x64 && cmake --build build --config Release && ctest --test-dir build -C Release
# Hors Windows, seuls les tests des contrôles (vecteurs partagés) sont construits.
cmake_minimum_required(VERSION 3.21)
project(jmethod_ent_login LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
# Bibliothèque C++ liée en statique (/MT) : un seul .exe, sans redistribuable Visual C++.
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")

add_library(entlogin_core STATIC src/json.cpp src/core.cpp)
target_include_directories(entlogin_core PUBLIC src)
if(MSVC)
  target_compile_options(entlogin_core PUBLIC /utf-8 /W4 /permissive-)
else()
  target_compile_options(entlogin_core PUBLIC -Wall -Wextra -Wpedantic)
endif()

enable_testing()
add_executable(vectors_test tests/vectors_test.cpp)
target_link_libraries(vectors_test PRIVATE entlogin_core)
add_test(NAME vectors COMMAND vectors_test "${CMAKE_CURRENT_SOURCE_DIR}/../vectors.json")

if(WIN32)
  # SDK WebView2 : paquet NuGet officiel, version fixe, vérifié par SHA-256.
  set(WEBVIEW2_VERSION "1.0.4370.26")
  set(WEBVIEW2_SHA256 "1c0dacac84b70109b3fd42f90c53a0ba942abc3a87590d7a4e0ccd86e4a06cf4")
  set(WEBVIEW2_PACKAGE "${CMAKE_BINARY_DIR}/microsoft.web.webview2.${WEBVIEW2_VERSION}.nupkg")
  set(WEBVIEW2_DIR "${CMAKE_BINARY_DIR}/webview2-${WEBVIEW2_VERSION}")
  if(NOT EXISTS "${WEBVIEW2_DIR}/build/native/include/WebView2.h")
    file(DOWNLOAD
      "https://api.nuget.org/v3-flatcontainer/microsoft.web.webview2/${WEBVIEW2_VERSION}/microsoft.web.webview2.${WEBVIEW2_VERSION}.nupkg"
      "${WEBVIEW2_PACKAGE}"
      EXPECTED_HASH SHA256=${WEBVIEW2_SHA256}
      TLS_VERIFY ON
      STATUS WEBVIEW2_STATUS)
    list(GET WEBVIEW2_STATUS 0 WEBVIEW2_CODE)
    if(NOT WEBVIEW2_CODE EQUAL 0)
      message(FATAL_ERROR "Téléchargement du SDK WebView2 impossible : ${WEBVIEW2_STATUS}")
    endif()
    file(ARCHIVE_EXTRACT INPUT "${WEBVIEW2_PACKAGE}" DESTINATION "${WEBVIEW2_DIR}" PATTERNS "build/native/*")
  endif()

  string(TOLOWER "${CMAKE_CXX_COMPILER_ARCHITECTURE_ID}" WEBVIEW2_ARCH)
  if(WEBVIEW2_ARCH STREQUAL "x64" OR WEBVIEW2_ARCH STREQUAL "arm64" OR WEBVIEW2_ARCH STREQUAL "x86")
    set(WEBVIEW2_LIB "${WEBVIEW2_DIR}/build/native/${WEBVIEW2_ARCH}/WebView2LoaderStatic.lib")
  else()
    message(FATAL_ERROR "Architecture non prise en charge : ${CMAKE_CXX_COMPILER_ARCHITECTURE_ID}")
  endif()

  # Sous-système Windows (WIN32) : aucune console ; stdin et stdout restent les tubes hérités.
  add_executable(jmethod-ent-login WIN32 src/main.cpp src/assessment_ocr.cpp app.manifest)
  set_property(TARGET jmethod-ent-login PROPERTY CXX_STANDARD 20)
  target_include_directories(jmethod-ent-login PRIVATE "${WEBVIEW2_DIR}/build/native/include")
  target_compile_definitions(jmethod-ent-login PRIVATE UNICODE _UNICODE)
  target_link_libraries(jmethod-ent-login PRIVATE entlogin_core "${WEBVIEW2_LIB}" version shlwapi ole32 user32 gdi32 advapi32 shell32 windowsapp)
endif()
