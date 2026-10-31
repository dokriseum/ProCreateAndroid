#include <gtest/gtest.h>

#include <cstring>

#include "atelier/version.h"

TEST(Version, IstNichtLeer) {
    ASSERT_NE(atelier::engineVersion(), nullptr);
    EXPECT_GT(std::strlen(atelier::engineVersion()), 0u);
}

TEST(Version, HatSemverForm) {
    const char* v = atelier::engineVersion();
    int dots = 0;
    for (const char* p = v; *p != '\0'; ++p) {
        if (*p == '.') ++dots;
    }
    EXPECT_EQ(dots, 2) << "Erwartet MAJOR.MINOR.PATCH, war: " << v;
}
