add_library(aura_server3_lib STATIC
  src/app.cpp
  src/brain_db.cpp
  src/brain_manager.cpp
  src/inspector.cpp
)

target_include_directories(aura_server3_lib
  PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(aura_server3_lib
  PUBLIC
    aura_common
    SQLite::SQLite3
)

add_executable(aura_server3 src/main.cpp)
target_link_libraries(aura_server3 PRIVATE aura_server3_lib)
