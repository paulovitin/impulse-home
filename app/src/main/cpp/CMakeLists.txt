cmake_minimum_required(VERSION 3.22.1)
project(impulse_rim LANGUAGES C CXX)

# Only decoder objects are needed. One pinned source tree serves all ABIs.
set(DRACO_GLTF_BITSTREAM ON CACHE BOOL "" FORCE)
set(DRACO_INSTALL OFF CACHE BOOL "" FORCE)
set(DRACO_TESTS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
set(CMAKE_CXX_STANDARD 17)
add_compile_options(-ffunction-sections -fdata-sections -Oz -flto=thin)
add_subdirectory("${DRACO_SOURCE}" draco EXCLUDE_FROM_ALL)

add_library(impulse_rim SHARED rim.cpp)
target_include_directories(impulse_rim PRIVATE "${DRACO_SOURCE}/src" "${CMAKE_BINARY_DIR}")
target_link_options(impulse_rim PRIVATE -flto=thin -Wl,--gc-sections -Wl,--icf=safe -Wl,--exclude-libs,ALL)
target_link_libraries(impulse_rim PRIVATE
    draco_attributes draco_compression_attributes_dec draco_compression_attributes_pred_schemes_dec
    draco_compression_bit_coders draco_compression_decode draco_compression_entropy
    draco_compression_mesh_dec draco_compression_options draco_compression_point_cloud_dec
    draco_core draco_dec_config draco_mesh draco_metadata draco_metadata_dec draco_point_cloud)
