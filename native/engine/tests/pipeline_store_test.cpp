#include <gtest/gtest.h>

#include <cstdio>
#include <filesystem>
#include <fstream>

#include "atelier/pipeline_store.h"

namespace fs = std::filesystem;
using atelier::PipelineStore;

namespace {

const std::vector<uint8_t> kData{1, 2, 3, 4, 5, 6, 7, 8, 9};

struct Folder {
    fs::path path;
    Folder() {
        path = fs::temp_directory_path() /
               (std::string("atelier-pipelines-") + ::testing::UnitTest::GetInstance()->current_test_info()->name());
        fs::remove_all(path);
        fs::create_directories(path);
    }
    ~Folder() { fs::remove_all(path); }
    fs::path file() const { return path / PipelineStore::kFileName; }
    fs::path marker() const { return path / PipelineStore::kMarkerName; }
};

/// Ein neuer Start der App: neue Ablage auf demselben Ordner.
std::unique_ptr<PipelineStore> start(const Folder& folder) {
    auto store = std::make_unique<PipelineStore>();
    store->setDirectory(folder.path.string());
    return store;
}

}  // namespace

TEST(PipelineStore, OhneOrdnerBleibtAllesLeer) {
    PipelineStore store;
    store.save("gpu", kData);
    EXPECT_TRUE(store.load("gpu").empty());
    store.proven();
}

TEST(PipelineStore, DatenUeberlebenDenNeustart) {
    Folder folder;
    EXPECT_TRUE(start(folder)->load("gpu").empty());
    start(folder)->save("gpu", kData);
    auto store = start(folder);
    EXPECT_EQ(store->load("gpu"), kData);
    EXPECT_TRUE(fs::exists(folder.marker()));
    store->proven();
    EXPECT_FALSE(fs::exists(folder.marker()));
    EXPECT_EQ(start(folder)->load("gpu"), kData);
}

TEST(PipelineStore, AndererTreiberBekommtNichts) {
    Folder folder;
    start(folder)->save("gpu|1", kData);
    EXPECT_TRUE(start(folder)->load("gpu|2").empty());
    EXPECT_FALSE(fs::exists(folder.marker()));
}

TEST(PipelineStore, AbsturzMitGeladenenDatenVerwirftDieDatei) {
    Folder folder;
    start(folder)->save("gpu", kData);
    EXPECT_FALSE(start(folder)->load("gpu").empty());  // endet ohne proven(): Absturz
    auto next = start(folder);
    EXPECT_TRUE(next->load("gpu").empty());
    EXPECT_FALSE(fs::exists(folder.file()));
    EXPECT_FALSE(fs::exists(folder.marker()));
    next->save("gpu", kData);  // neu übersetzt, neu abgelegt
    EXPECT_EQ(start(folder)->load("gpu"), kData);
}

TEST(PipelineStore, MerkdateiBleibtBisAlleGeraeteFertigSind) {
    Folder folder;
    start(folder)->save("gpu", kData);
    auto store = start(folder);
    EXPECT_FALSE(store->load("gpu").empty());
    EXPECT_FALSE(store->load("gpu").empty());  // zweites Gerät desselben Prozesses, kein Absturz
    store->proven();
    EXPECT_TRUE(fs::exists(folder.marker()));
    store->proven();
    EXPECT_FALSE(fs::exists(folder.marker()));
}

TEST(PipelineStore, VeraenderteOderAbgeschnitteneDateiZaehltNicht) {
    Folder folder;
    start(folder)->save("gpu", kData);
    const auto size = fs::file_size(folder.file());
    {
        std::fstream f(folder.file(), std::ios::in | std::ios::out | std::ios::binary);
        f.seekp(static_cast<std::streamoff>(size) - 1);
        f.put(static_cast<char>(0x7F));
    }
    EXPECT_TRUE(start(folder)->load("gpu").empty());
    start(folder)->save("gpu", kData);
    for (auto length = size; length-- > 0;) {
        fs::resize_file(folder.file(), length);
        EXPECT_TRUE(start(folder)->load("gpu").empty()) << length;
    }
}
