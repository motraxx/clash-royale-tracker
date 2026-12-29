// crpeek - find cipher objects in a running Clash Royale process and print their key/nonce state.
// Usage: crpeek <pid> <vtable_hex>
// Output:
//   TIME <seconds.nanoseconds>
//   OBJ <addr_hex> <key_hex32> <nonce_hex24> <counter_le_hex16>
#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <errno.h>
#include <time.h>
#include <unistd.h>
#include <sys/uio.h>

typedef struct { uint64_t start, end; int rw; char path[256]; } Region;

static int parse_maps(pid_t pid, Region **out, size_t *n) {
    char fn[64]; snprintf(fn, sizeof fn, "/proc/%d/maps", pid);
    FILE *f = fopen(fn, "r");
    if (!f) return -1;
    char line[1024]; size_t cap = 0; *n = 0; *out = NULL;
    while (fgets(line, sizeof line, f)) {
        unsigned long long s, e; char perms[8]; char path[256] = "";
        int got = sscanf(line, "%llx-%llx %7s %*s %*s %*s %255[^\n]", &s, &e, perms, path);
        if (got < 3) continue;
        if (perms[0] != 'r' || perms[1] != 'w') continue;
        if (strstr(path, "/dev/") || strstr(path, "kgsl") || strstr(path, "dmabuf") ||
            strstr(path, "vulkan") || strstr(path, "gralloc") || strstr(path, "dalvik") ||
            strstr(path, "jit") || strstr(path, "memfd")) continue;
        if (*n == cap) { cap = cap ? cap * 2 : 64; *out = realloc(*out, cap * sizeof(Region)); }
        Region *r = &(*out)[(*n)++];
        r->start = s; r->end = e; r->rw = 1;
        // trim leading spaces in path
        char *p = path; while (*p == ' ' || *p == '\t') p++;
        snprintf(r->path, sizeof r->path, "%s", p);
    }
    fclose(f);
    return 0;
}

static ssize_t read_remote(pid_t pid, uint64_t addr, void *buf, size_t len) {
    struct iovec local = { buf, len };
    struct iovec remote = { (void *)(uintptr_t)addr, len };
    return process_vm_readv(pid, &local, 1, &remote, 1, 0);
}

int main(int argc, char **argv) {
    if (argc != 3) {
        fprintf(stderr, "usage: %s <pid> <vtable_hex>\n", argv[0]);
        return 2;
    }
    pid_t pid = (pid_t)atoi(argv[1]);
    uint64_t vtable = strtoull(argv[2], NULL, 16);
    Region *regs = NULL; size_t nregs = 0;
    if (parse_maps(pid, &regs, &nregs) != 0) { perror("maps"); return 1; }

    const size_t CHUNK = 1 << 20;
    uint8_t *buf = malloc(CHUNK + 16);
    if (!buf) return 1;
    uint8_t needle[8]; memcpy(needle, &vtable, 8);
    uint64_t addrs[32]; size_t naddrs = 0;
    for (size_t ri = 0; ri < nregs; ri++) {
        Region *r = &regs[ri];
        uint64_t a = r->start;
        while (a < r->end) {
            size_t want = r->end - a > CHUNK ? CHUNK : (size_t)(r->end - a);
            ssize_t got = read_remote(pid, a, buf, want);
            if (got <= 0) {
                // page-by-page fallback
                size_t step = 4096;
                for (size_t off = 0; off < want; off += step) {
                    size_t n = want - off > step ? step : want - off;
                    ssize_t m = read_remote(pid, a + off, buf + off, n);
                    if (m != (ssize_t)n) memset(buf + off, 0, n);
                }
                got = (ssize_t)want;
            }
            for (ssize_t o = 0; o + 8 <= got; o++) {
                if (memcmp(buf + o, needle, 8) != 0) continue;
                uint64_t addr = a + (uint64_t)o;
                uint8_t obj[64];
                if (read_remote(pid, addr, obj, sizeof obj) != (ssize_t)sizeof obj) continue;
                if (memcmp(obj, needle, 8) != 0) continue;
                int dup = 0;
                for (size_t k = 0; k < naddrs; k++) if (addrs[k] == addr) dup = 1;
                if (!dup && naddrs < sizeof(addrs)/sizeof(addrs[0])) addrs[naddrs++] = addr;
            }
            a += (uint64_t)got;
        }
    }
    // Re-read the objects at the last moment so the printed nonce snapshot and TIME match.
    struct timespec snap_time;
    clock_gettime(CLOCK_REALTIME, &snap_time);
    unsigned long long found = 0;
    for (size_t k = 0; k < naddrs; k++) {
        uint64_t addr = addrs[k];
        uint8_t obj[64];
        if (read_remote(pid, addr, obj, sizeof obj) != (ssize_t)sizeof obj) continue;
        if (memcmp(obj, needle, 8) != 0) continue;
        uint64_t ctr = 0; memcpy(&ctr, obj + 40, 8);
        printf("OBJ 0x%llx ", (unsigned long long)addr);
        for (int i = 8; i < 40; i++) printf("%02x", obj[i]);
        printf(" ");
        for (int i = 40; i < 64; i++) printf("%02x", obj[i]);
        printf(" %016llx\n", (unsigned long long)ctr);
        found++;
    }
    clock_gettime(CLOCK_REALTIME, &snap_time);
    printf("TIME %ld.%09ld\n", (long)snap_time.tv_sec, snap_time.tv_nsec);
    fflush(stdout);
    fprintf(stderr, "crpeek: found %llu object(s), scanned %zu rw regions\n", found, nregs);
    free(buf); free(regs);
    return found ? 0 : 3;
}
