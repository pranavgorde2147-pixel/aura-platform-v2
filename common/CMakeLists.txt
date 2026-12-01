add_library(aura_common STATIC
  src/config.cpp
  src/crypto.cpp
  src/http_client.cpp
  src/logger.cpp
  src/validator.cpp
)

target_include_directories(aura_common
  PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/include
)

target_link_libraries(aura_common
  PUBLIC
    nlohmann_json::nlohmann_json
    httplib::httplib
    OpenSSL::SSL
    OpenSSL::Crypto
    CURL::libcurl
    Threads::Threads
)
