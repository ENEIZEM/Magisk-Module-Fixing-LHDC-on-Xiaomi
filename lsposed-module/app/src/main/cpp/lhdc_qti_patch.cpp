#include "native_api.hpp"

#include <link.h>

#include <algorithm>
#include <array>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <limits.h>
#include <mutex>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/log.h>
#endif

namespace {

constexpr char kLogTag[] = "LHDC-V5-Native";
constexpr char kTargetSoname[] = "libbluetooth_qti.so";
constexpr uint64_t kExpectedFileSize = 6980240ULL;
constexpr uintptr_t kExpectedImageSpan = 0x7d4000U;
constexpr size_t kMaxLoadSegments = 32;

void log_info(const char *message) {
#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_INFO, kLogTag, "%s", message);
#else
    std::fprintf(stderr, "I/%s: %s\n", kLogTag, message);
#endif
}

void log_error(const char *message) {
#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s", message);
#else
    std::fprintf(stderr, "E/%s: %s\n", kLogTag, message);
#endif
}

struct PatchSite {
    uintptr_t offset;
    uint8_t before[4];
    uint8_t after[4];
};

constexpr PatchSite kPatchSites[] = {
    {0x4908f8U, {0xe9, 0xa0, 0x80, 0x52}, {0x89, 0x21, 0x81, 0x52}},
    {0x4908fcU, {0xc9, 0xe0, 0xa0, 0x72}, {0x49, 0x61, 0xa1, 0x72}},
    {0x49090cU, {0x19, 0x09, 0x00, 0x12}, {0x19, 0x0d, 0x00, 0x12}},
    {0x490918U, {0x08, 0x09, 0x40, 0x92}, {0x08, 0x0d, 0x40, 0x92}},
    {0x490954U, {0x09, 0x20, 0x80, 0x52}, {0x89, 0xa0, 0x80, 0x52}},
    {0x490958U, {0x69, 0xa0, 0xa0, 0x72}, {0xe9, 0x20, 0xa1, 0x72}},
    {0x490968U, {0x19, 0x09, 0x00, 0x12}, {0x19, 0x0d, 0x00, 0x12}},
    {0x490974U, {0x08, 0x09, 0x40, 0x92}, {0x08, 0x0d, 0x40, 0x92}},
};

constexpr char kStockSha256[] =
    "4fb92ba550d1287224a489ddc89ffa27f8000cb883eb2358c7d09376c64a3734";
constexpr char kWhitelistPatchedSha256[] =
    "6efcef4bae6ec535d7874fc3e2da7f833effbd8b88ff53c0c9c9fec3d6efdd14";

// Small self-contained SHA-256 implementation; avoids relying on private
// Android/BoringSSL symbols that are not part of the NDK public API.
struct Sha256 {
    uint32_t h[8] = {
        0x6a09e667U, 0xbb67ae85U, 0x3c6ef372U, 0xa54ff53aU,
        0x510e527fU, 0x9b05688cU, 0x1f83d9abU, 0x5be0cd19U
    };
    uint64_t bits = 0;
    uint8_t block[64]{};
    size_t used = 0;

    static uint32_t rotr(uint32_t x, unsigned n) {
        return (x >> n) | (x << (32U - n));
    }

    void transform() {
        static constexpr uint32_t k[64] = {
            0x428a2f98U,0x71374491U,0xb5c0fbcfU,0xe9b5dba5U,
            0x3956c25bU,0x59f111f1U,0x923f82a4U,0xab1c5ed5U,
            0xd807aa98U,0x12835b01U,0x243185beU,0x550c7dc3U,
            0x72be5d74U,0x80deb1feU,0x9bdc06a7U,0xc19bf174U,
            0xe49b69c1U,0xefbe4786U,0x0fc19dc6U,0x240ca1ccU,
            0x2de92c6fU,0x4a7484aaU,0x5cb0a9dcU,0x76f988daU,
            0x983e5152U,0xa831c66dU,0xb00327c8U,0xbf597fc7U,
            0xc6e00bf3U,0xd5a79147U,0x06ca6351U,0x14292967U,
            0x27b70a85U,0x2e1b2138U,0x4d2c6dfcU,0x53380d13U,
            0x650a7354U,0x766a0abbU,0x81c2c92eU,0x92722c85U,
            0xa2bfe8a1U,0xa81a664bU,0xc24b8b70U,0xc76c51a3U,
            0xd192e819U,0xd6990624U,0xf40e3585U,0x106aa070U,
            0x19a4c116U,0x1e376c08U,0x2748774cU,0x34b0bcb5U,
            0x391c0cb3U,0x4ed8aa4aU,0x5b9cca4fU,0x682e6ff3U,
            0x748f82eeU,0x78a5636fU,0x84c87814U,0x8cc70208U,
            0x90befffaU,0xa4506cebU,0xbef9a3f7U,0xc67178f2U
        };
        uint32_t w[64]{};
        for (size_t i = 0; i < 16; ++i) {
            const size_t j = i * 4;
            w[i] = (uint32_t(block[j]) << 24U) | (uint32_t(block[j+1]) << 16U)
                 | (uint32_t(block[j+2]) << 8U) | uint32_t(block[j+3]);
        }
        for (size_t i = 16; i < 64; ++i) {
            const uint32_t s0 = rotr(w[i-15],7) ^ rotr(w[i-15],18) ^ (w[i-15] >> 3U);
            const uint32_t s1 = rotr(w[i-2],17) ^ rotr(w[i-2],19) ^ (w[i-2] >> 10U);
            w[i] = w[i-16] + s0 + w[i-7] + s1;
        }
        uint32_t a=h[0], b=h[1], c=h[2], d=h[3];
        uint32_t e=h[4], f=h[5], g=h[6], x=h[7];
        for (size_t i = 0; i < 64; ++i) {
            const uint32_t s1=rotr(e,6)^rotr(e,11)^rotr(e,25);
            const uint32_t ch=(e&f)^((~e)&g);
            const uint32_t t1=x+s1+ch+k[i]+w[i];
            const uint32_t s0=rotr(a,2)^rotr(a,13)^rotr(a,22);
            const uint32_t maj=(a&b)^(a&c)^(b&c);
            const uint32_t t2=s0+maj;
            x=g; g=f; f=e; e=d+t1; d=c; c=b; b=a; a=t1+t2;
        }
        h[0]+=a; h[1]+=b; h[2]+=c; h[3]+=d;
        h[4]+=e; h[5]+=f; h[6]+=g; h[7]+=x;
    }

    void update(const uint8_t *data, size_t length) {
        for (size_t i=0; i<length; ++i) {
            block[used++] = data[i];
            if (used == sizeof(block)) {
                transform();
                bits += 512U;
                used = 0;
            }
        }
    }

    void finish(uint8_t out[32]) {
        bits += uint64_t(used) * 8U;
        block[used++] = 0x80U;
        if (used > 56U) {
            while (used < 64U) block[used++] = 0;
            transform();
            used = 0;
        }
        while (used < 56U) block[used++] = 0;
        for (int i=7; i>=0; --i) block[used++] = uint8_t(bits >> (i*8));
        transform();
        for (size_t i=0; i<8; ++i) {
            out[i*4]   = uint8_t(h[i] >> 24U);
            out[i*4+1] = uint8_t(h[i] >> 16U);
            out[i*4+2] = uint8_t(h[i] >> 8U);
            out[i*4+3] = uint8_t(h[i]);
        }
    }
};

void to_hex(const uint8_t digest[32], char output[65]) {
    static constexpr char hex[] = "0123456789abcdef";
    for (size_t i=0; i<32; ++i) {
        output[i*2] = hex[digest[i] >> 4U];
        output[i*2+1] = hex[digest[i] & 0x0fU];
    }
    output[64] = '\0';
}

bool verify_file_identity(const char *path) {
    if (path == nullptr || path[0] == '\0') {
        log_error("target library has no readable path");
        return false;
    }
    const int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        log_error("cannot open target library for SHA-256");
        return false;
    }

    struct stat st {};
    if (fstat(fd, &st) != 0 || uint64_t(st.st_size) != kExpectedFileSize) {
        close(fd);
        log_error("target library file size mismatch");
        return false;
    }

    Sha256 sha;
    std::array<uint8_t, 32768> buffer{};
    while (true) {
        const ssize_t count = read(fd, buffer.data(), buffer.size());
        if (count == 0) break;
        if (count < 0) {
            if (errno == EINTR) continue;
            close(fd);
            log_error("target library SHA-256 read failed");
            return false;
        }
        sha.update(buffer.data(), static_cast<size_t>(count));
    }
    close(fd);

    uint8_t digest[32]{};
    char actual[65]{};
    sha.finish(digest);
    to_hex(digest, actual);
    const bool known = std::strcmp(actual, kStockSha256) == 0
            || std::strcmp(actual, kWhitelistPatchedSha256) == 0;
    if (!known) {
        log_error("unrecognized target library SHA-256");
    }
    return known;
}

struct Segment {
    uintptr_t vaddr;
    uintptr_t offset;
    uintptr_t memsz;
    uint32_t flags;
};

struct ModuleInfo {
    bool found = false;
    uintptr_t load_bias = 0;
    uintptr_t min_vaddr = UINTPTR_MAX;
    uintptr_t max_vaddr = 0;
    uintptr_t image_span = 0;
    char path[PATH_MAX]{};
    Segment segments[kMaxLoadSegments]{};
    size_t segment_count = 0;
};

uintptr_t align_down(uintptr_t value, uintptr_t alignment) {
    return value & ~(alignment - 1U);
}

uintptr_t align_up(uintptr_t value, uintptr_t alignment) {
    return (value + alignment - 1U) & ~(alignment - 1U);
}

int find_target_module(struct dl_phdr_info *info, size_t, void *opaque) {
    auto *result = static_cast<ModuleInfo *>(opaque);
    if (info->dlpi_name == nullptr || info->dlpi_name[0] == '\0') return 0;

    const char *base_name = std::strrchr(info->dlpi_name, '/');
    base_name = base_name == nullptr ? info->dlpi_name : base_name + 1;
    if (std::strcmp(base_name, kTargetSoname) != 0) return 0;

    ModuleInfo candidate{};
    candidate.found = true;
    candidate.load_bias = static_cast<uintptr_t>(info->dlpi_addr);
    std::snprintf(candidate.path, sizeof(candidate.path), "%s", info->dlpi_name);

    for (ElfW(Half) i=0; i<info->dlpi_phnum; ++i) {
        const ElfW(Phdr) &p = info->dlpi_phdr[i];
        if (p.p_type != PT_LOAD) continue;
        if (candidate.segment_count >= kMaxLoadSegments) {
            candidate.found = false;
            return 1;
        }
        const uintptr_t vaddr = static_cast<uintptr_t>(p.p_vaddr);
        const uintptr_t memsz = static_cast<uintptr_t>(p.p_memsz);
        candidate.min_vaddr = std::min(candidate.min_vaddr, vaddr);
        candidate.max_vaddr = std::max(candidate.max_vaddr, vaddr + memsz);
        candidate.segments[candidate.segment_count++] = {
            vaddr, static_cast<uintptr_t>(p.p_offset), memsz,
            static_cast<uint32_t>(p.p_flags)
        };
    }

    if (!candidate.segment_count || candidate.min_vaddr == UINTPTR_MAX) {
        candidate.found = false;
        return 1;
    }
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        candidate.found = false;
        return 1;
    }
    const uintptr_t page = static_cast<uintptr_t>(page_size);
    candidate.image_span = align_up(candidate.max_vaddr, page)
            - align_down(candidate.min_vaddr, page);
    *result = candidate;
    return 1;
}

bool executable_segment_for_site(
        const ModuleInfo &module, uintptr_t offset, int *protection) {
    for (size_t i=0; i<module.segment_count; ++i) {
        const Segment &s = module.segments[i];
        if (offset < s.vaddr || offset + 4U > s.vaddr + s.memsz) continue;
        if ((s.flags & PF_X) == 0) return false;

        // Verified for the supported ELF only; do not generalize this relation.
        if (s.offset + (offset - s.vaddr) != offset) return false;

        int prot = 0;
        if (s.flags & PF_R) prot |= PROT_READ;
        if (s.flags & PF_W) prot |= PROT_WRITE;
        if (s.flags & PF_X) prot |= PROT_EXEC;
        *protection = prot;
        return true;
    }
    return false;
}

bool apply_patch_to_target() {
#if !defined(__aarch64__)
    log_error("ARM64-only helper; no memory was changed");
    return false;
#else
    ModuleInfo module{};
    dl_iterate_phdr(find_target_module, &module);
    if (!module.found) return false;

    if (module.min_vaddr != 0 || module.image_span != kExpectedImageSpan) {
        log_error("target ELF mapped-image size mismatch; refusing patch");
        return false;
    }
    if (!verify_file_identity(module.path)) {
        log_error("target ELF SHA-256 guard failed; refusing patch");
        return false;
    }

    const long page_raw = sysconf(_SC_PAGESIZE);
    if (page_raw <= 0) {
        log_error("cannot determine memory page size");
        return false;
    }
    const uintptr_t page_size = static_cast<uintptr_t>(page_raw);
    const uintptr_t page = align_down(
            module.load_bias + kPatchSites[0].offset, page_size);

    int original_protection = -1;
    for (const PatchSite &site : kPatchSites) {
        const uintptr_t address = module.load_bias + site.offset;
        if (align_down(address, page_size) != page) {
            log_error("patch sites span multiple pages; refusing patch");
            return false;
        }
        int protection = 0;
        if (!executable_segment_for_site(module, site.offset, &protection)) {
            log_error("instruction offset is not in the expected executable PT_LOAD");
            return false;
        }
        if (original_protection < 0) original_protection = protection;
        else if (original_protection != protection) {
            log_error("patch-site page protections disagree");
            return false;
        }
    }

    bool all_original = true;
    bool all_patched = true;
    for (const PatchSite &site : kPatchSites) {
        const auto *actual = reinterpret_cast<const uint8_t *>(
                module.load_bias + site.offset);
        all_original &= std::memcmp(actual, site.before, 4) == 0;
        all_patched &= std::memcmp(actual, site.after, 4) == 0;
    }
    if (all_patched) {
        log_info("QTI zero-limit correction is already present");
        return true;
    }
    if (!all_original) {
        log_error("instruction mismatch or partial patch; refusing every write");
        return false;
    }
    if (original_protection < 0 || (original_protection & PROT_EXEC) == 0) {
        log_error("unexpected target code-page protection");
        return false;
    }

    if (mprotect(reinterpret_cast<void *>(page), page_size,
                 original_protection | PROT_WRITE) != 0) {
        log_error("could not make the guarded code page writable");
        return false;
    }
    for (const PatchSite &site : kPatchSites) {
        std::memcpy(reinterpret_cast<void *>(module.load_bias + site.offset),
                site.after, sizeof(site.after));
    }
    __builtin___clear_cache(reinterpret_cast<char *>(page),
            reinterpret_cast<char *>(page + page_size));

    if (mprotect(reinterpret_cast<void *>(page), page_size,
                 original_protection) != 0) {
        const bool fallback = mprotect(reinterpret_cast<void *>(page), page_size,
                PROT_READ | PROT_EXEC) == 0;
        log_error(fallback
                ? "restored code page to RX fallback protection"
                : "WARNING: failed to restore original code-page protection");
        if (!fallback) return false;
    }

    for (const PatchSite &site : kPatchSites) {
        const auto *actual = reinterpret_cast<const uint8_t *>(
                module.load_bias + site.offset);
        if (std::memcmp(actual, site.after, 4) != 0) {
            log_error("post-patch verification failed");
            return false;
        }
    }
    log_info("QTI zero-limit correction applied: all 8 guarded instructions verified");
    return true;
#endif
}

std::mutex g_patch_mutex;
bool g_patch_attempted = false;

void try_apply_if_loaded() {
    std::lock_guard<std::mutex> lock(g_patch_mutex);
    if (g_patch_attempted) return;

    if (apply_patch_to_target()) {
        g_patch_attempted = true;
        return;
    }

    ModuleInfo current{};
    dl_iterate_phdr(find_target_module, &current);
    // Keep waiting only while the target soname is not loaded. A recognized
    // but rejected target is not retried on later library-load callbacks.
    if (current.found) g_patch_attempted = true;
}

void on_library_loaded(const char *name, void *) {
    if (name == nullptr) return;
    const char *base_name = std::strrchr(name, '/');
    base_name = base_name == nullptr ? name : base_name + 1;
    if (std::strcmp(base_name, kTargetSoname) == 0) try_apply_if_loaded();
}

}  // namespace

extern "C" __attribute__((visibility("default"), used))
NativeOnModuleLoaded native_init(const NativeAPIEntries *entries) {
    if (entries == nullptr) {
        log_error("LSPosed Native API table is null; callback was not registered");
        return nullptr;
    }
    log_info("LSPosed Native Hook API initialized");

    // Handle a library loaded before System.loadLibrary(), as well as future
    // dlopen events delivered through this callback.
    try_apply_if_loaded();
    return on_library_loaded;
}
