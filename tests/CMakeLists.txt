add_executable(aura_unit_tests
  test_crypto_and_validation.cpp
  test_brain_storage.cpp
)
target_link_libraries(aura_unit_tests PRIVATE aura_server3_lib aura_common GTest::gtest_main)
add_test(NAME aura_unit_tests COMMAND aura_unit_tests)

add_executable(aura_acceptance_tests
  test_acceptance_e2e.cpp
)
target_link_libraries(aura_acceptance_tests PRIVATE aura_server1_lib aura_server2_lib aura_server3_lib aura_common GTest::gtest_main)
add_test(NAME aura_acceptance_tests COMMAND aura_acceptance_tests)
