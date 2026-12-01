add_library(aura_server2_lib STATIC
  src/ai_provider.cpp
  src/app.cpp
  src/brain_client.cpp
  src/tool_executor.cpp
)

target_include_directories(aura_server2_lib
  PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(aura_server2_lib
  PUBLIC
    aura_common
)

add_executable(aura_server2 src/main.cpp)
target_link_libraries(aura_server2 PRIVATE aura_server2_lib)
