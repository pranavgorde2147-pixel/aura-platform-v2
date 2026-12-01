add_library(aura_server1_lib STATIC
  src/app.cpp
  src/platform_db.cpp
)

target_include_directories(aura_server1_lib
  PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(aura_server1_lib
  PUBLIC
    aura_common
    PostgreSQL::PostgreSQL
    SQLite::SQLite3
)

add_executable(aura_server1 src/main.cpp)
target_link_libraries(aura_server1 PRIVATE aura_server1_lib)
