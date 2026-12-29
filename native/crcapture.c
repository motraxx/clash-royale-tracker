// crcapture - minimal self-contained packet capture helper for CR Tracker.
// Captures IPv4 TCP/UDP packets on port 9339 through an AF_PACKET socket and
// writes a standard pcap stream (LINKTYPE_RAW = 101) to stdout, one record per
// packet, without standard output buffering. No libpcap or other dependencies.
//
// Usage: crcapture
// Requires root (CAP_NET_RAW).
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <linux/filter.h>
#include <linux/if_ether.h>
#include <linux/if_packet.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

#define FILTER_PORT 9339
#define LINKTYPE_RAW 101
#define SNAPLEN 262144

static int write_all(int fd, const void *buf, size_t len) {
    const uint8_t *p = (const uint8_t *)buf;
    while (len > 0) {
        ssize_t n = write(fd, p, len);
        if (n < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (n == 0) return -1;
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

static void put_le16(uint8_t *p, uint16_t v) {
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
}

static void put_le32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)v;
    p[1] = (uint8_t)(v >> 8);
    p[2] = (uint8_t)(v >> 16);
    p[3] = (uint8_t)(v >> 24);
}

static uint16_t be16(const uint8_t *p) {
    return (uint16_t)(((uint16_t)p[0] << 8) | p[1]);
}

int main(void) {
    signal(SIGPIPE, SIG_IGN);
    // Best-effort realtime priority (replaces external /system/bin/nice).
    (void)setpriority(PRIO_PROCESS, 0, -10);

    // ETH_P_ALL (not ETH_P_IP) is required to receive outgoing client->server packets:
    // protocol-specific packet sockets are only tapped for incoming traffic by Linux.
    int fd = socket(AF_PACKET, SOCK_DGRAM, htons(ETH_P_ALL));
    if (fd < 0) {
        fprintf(stderr, "crcapture: socket(AF_PACKET): %s\n", strerror(errno));
        return 1;
    }
    int rcvbuf = 4 * 1024 * 1024;
    (void)setsockopt(fd, SOL_SOCKET, SO_RCVBUF, &rcvbuf, sizeof rcvbuf);
    int one = 1;
    int haveSoTimestamp = setsockopt(fd, SOL_SOCKET, SO_TIMESTAMP, &one, sizeof one) == 0;

    // Kernel classic BPF filter: IPv4, non-fragment, TCP/UDP, source or destination port 9339.
    // SOCK_DGRAM data starts at the IP header for IPv4 frames; check version nibble first.
    struct sock_filter code[] = {
        BPF_STMT(BPF_LD | BPF_B | BPF_ABS, 0),                    // version/IHL
        BPF_STMT(BPF_ALU | BPF_AND | BPF_K, 0xF0),
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 0x40, 0, 12),         // IPv4? else drop 15
        BPF_STMT(BPF_LD | BPF_H | BPF_ABS, 6),                    // flags/fragment offset
        BPF_JUMP(BPF_JMP | BPF_JSET | BPF_K, 0x3fff, 10, 0),      // drop fragments 15
        BPF_STMT(BPF_LD | BPF_B | BPF_ABS, 9),                    // protocol
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 6, 2, 0),             // TCP -> 9
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, 17, 1, 0),            // UDP -> 9
        BPF_STMT(BPF_RET | BPF_K, 0),                             // drop 8
        BPF_STMT(BPF_LDX | BPF_B | BPF_MSH, 0),                   // X = IP header length
        BPF_STMT(BPF_LD | BPF_H | BPF_IND, 0),                    // source port
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, FILTER_PORT, 4, 0),   // -> accept 16
        BPF_STMT(BPF_LD | BPF_H | BPF_IND, 2),                    // destination port
        BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, FILTER_PORT, 2, 0),   // -> accept 16
        BPF_STMT(BPF_RET | BPF_K, 0),                             // drop 14
        BPF_STMT(BPF_RET | BPF_K, 0),                             // drop 15
        BPF_STMT(BPF_RET | BPF_K, 0xffff),                        // accept 16
    };
    struct sock_fprog prog;
    prog.len = (unsigned short)(sizeof(code) / sizeof(code[0]));
    prog.filter = code;
    if (setsockopt(fd, SOL_SOCKET, SO_ATTACH_FILTER, &prog, sizeof prog) != 0) {
        fprintf(stderr, "crcapture: SO_ATTACH_FILTER: %s (continuing with userspace filter)\n",
                strerror(errno));
    }

    // Pcap global header: little-endian, microsecond timestamps, LINKTYPE_RAW (IPv4).
    uint8_t hdr[24];
    memset(hdr, 0, sizeof hdr);
    put_le32(hdr + 0, 0xa1b2c3d4U);
    put_le16(hdr + 4, 2);
    put_le16(hdr + 6, 4);
    put_le32(hdr + 16, SNAPLEN);
    put_le32(hdr + 20, LINKTYPE_RAW);
    if (write_all(STDOUT_FILENO, hdr, sizeof hdr) != 0) {
        close(fd);
        return 0;
    }

    static uint8_t pkt[16 + 65536];
    union {
        struct cmsghdr align;
        uint8_t buf[CMSG_SPACE(sizeof(struct timeval))];
    } ctrl;
    for (;;) {
        struct iovec iov;
        iov.iov_base = pkt + 16;
        iov.iov_len = 65536;
        struct msghdr msg;
        memset(&msg, 0, sizeof msg);
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        msg.msg_control = ctrl.buf;
        msg.msg_controllen = sizeof ctrl.buf;
        ssize_t n = recvmsg(fd, &msg, 0);
        if (n < 0) {
            if (errno == EINTR) continue;
            fprintf(stderr, "crcapture: recvmsg: %s\n", strerror(errno));
            break;
        }
        if (n < 20) continue;
        const uint8_t *ip = pkt + 16;
        if ((ip[0] >> 4) != 4) continue;
        int ihl = (ip[0] & 0x0f) * 4;
        if (ihl < 20 || n < ihl + 4) continue;
        int proto = ip[9];
        if (proto != 6 && proto != 17) continue; // TCP / UDP
        int frag = be16(ip + 6);
        if ((frag & 0x3fff) != 0) continue; // fragments are ignored by the app parser
        uint16_t sp = be16(ip + ihl);
        uint16_t dp = be16(ip + ihl + 2);
        if (sp != FILTER_PORT && dp != FILTER_PORT) continue;

        struct timeval tv;
        int haveTs = 0;
        if (haveSoTimestamp && msg.msg_flags == 0) {
            for (struct cmsghdr *cm = CMSG_FIRSTHDR(&msg); cm;
                 cm = CMSG_NXTHDR(&msg, cm)) {
                if (cm->cmsg_level == SOL_SOCKET && cm->cmsg_type == SCM_TIMESTAMP
                        && cm->cmsg_len >= CMSG_LEN(sizeof(struct timeval))) {
                    memcpy(&tv, CMSG_DATA(cm), sizeof tv);
                    haveTs = 1;
                    break;
                }
            }
        }
        if (!haveTs && gettimeofday(&tv, NULL) != 0) {
            tv.tv_sec = 0;
            tv.tv_usec = 0;
        }
        uint32_t caplen = (uint32_t)n;
        put_le32(pkt + 0, (uint32_t)tv.tv_sec);
        put_le32(pkt + 4, (uint32_t)tv.tv_usec);
        put_le32(pkt + 8, caplen);
        put_le32(pkt + 12, caplen);
        if (write_all(STDOUT_FILENO, pkt, 16 + (size_t)caplen) != 0) break;
    }
    close(fd);
    return 0;
}
