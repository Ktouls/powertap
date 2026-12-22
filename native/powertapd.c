/*
 * powertapd - root helper for PowerTap (double-press power key)
 *
 * Enumerates /dev/input/event* devices that are dedicated to the power key,
 * grabs them exclusively (EVIOCGRAB) and reports KEY_POWER events on stdout
 * as lines:  PWR DOWN / PWR UP / PWR REPEAT
 *
 * Only devices whose key set is a subset of {KEY_POWER, KEY_WAKEUP, KEY_SLEEP,
 * KEY_POWER2} and which have no EV_ABS (touch) capability are grabbed, so that
 * volume keys, touchscreens, etc. are never stolen from the system.
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <unistd.h>

#define MAX_DEVS 16

struct pdev {
    int fd;
    char path[64];
    char name[128];
};

static volatile sig_atomic_t g_stop = 0;

static void on_sig(int sig) {
    (void)sig;
    g_stop = 1;
}

static int bit_is_set(const unsigned long *bits, int n) {
    return (int)((bits[n / (int)(8 * sizeof(long))] >> (n % (int)(8 * sizeof(long)))) & 1UL);
}

static int is_power_only_device(int fd, const char *name) {
    unsigned long evbits[(EV_MAX + 8 * sizeof(long)) / (8 * sizeof(long)) + 1];
    unsigned long keybits[(KEY_MAX + 8 * sizeof(long)) / (8 * sizeof(long)) + 1];
    memset(evbits, 0, sizeof(evbits));
    memset(keybits, 0, sizeof(keybits));

    if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0) return 0;
    if (!bit_is_set(evbits, EV_KEY)) return 0;
    /* Never grab touchscreens or devices that are not plain keys. */
    if (bit_is_set(evbits, EV_ABS) || bit_is_set(evbits, EV_REL)) return 0;
    if (bit_is_set(evbits, EV_SW) || bit_is_set(evbits, EV_MSC)) {
        /* EV_SW: lid / headset switches usually mean a shared gpio-keys. */
        return 0;
    }
    (void)name;

    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keybits)), keybits) < 0) return 0;
    if (!bit_is_set(keybits, KEY_POWER)) return 0;

    for (int k = 0; k <= KEY_MAX; k++) {
        if (!bit_is_set(keybits, k)) continue;
        if (k == KEY_POWER || k == KEY_WAKEUP || k == KEY_SLEEP || k == KEY_POWER2) continue;
        /* Any other key on this device: it is shared, leave it to the system. */
        return 0;
    }
    return 1;
}

int main(int argc, char **argv) {
    (void)argc;
    (void)argv;
    struct pdev devs[MAX_DEVS];
    int ndev = 0;

    /* Exit if the parent (su / the app side of the pipe) goes away, and never
     * keep grabbing the power key as an orphan: stdin EOF / SIGPIPE also stop us. */
    prctl(PR_SET_PDEATHSIG, SIGTERM);
    if (getppid() == 1) return 1;
    signal(SIGTERM, on_sig);
    signal(SIGINT, on_sig);
    signal(SIGHUP, on_sig);
    setvbuf(stdout, NULL, _IOLBF, 0);

    DIR *dir = opendir("/dev/input");
    if (!dir) {
        printf("ERR opendir /dev/input: %s\n", strerror(errno));
        return 1;
    }
    struct dirent *de;
    char names[MAX_DEVS][128];
    while ((de = readdir(dir)) != NULL && ndev < MAX_DEVS) {
        if (strncmp(de->d_name, "event", 5) != 0) continue;
        char path[64];
        snprintf(path, sizeof(path), "/dev/input/%s", de->d_name);
        int fd = open(path, O_RDWR | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        char name[128] = {0};
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) < 0) snprintf(name, sizeof(name), "?");
        if (!is_power_only_device(fd, name)) {
            close(fd);
            continue;
        }
        if (ioctl(fd, EVIOCGRAB, 1) < 0) {
            printf("ERR grab %s (%s): %s\n", path, name, strerror(errno));
            close(fd);
            continue;
        }
        snprintf(names[ndev], sizeof(names[ndev]), "%s", name);
        snprintf(devs[ndev].path, sizeof(devs[ndev].path), "%s", path);
        snprintf(devs[ndev].name, sizeof(devs[ndev].name), "%s", name);
        devs[ndev].fd = fd;
        ndev++;
    }
    closedir(dir);

    printf("READY %d\n", ndev);
    for (int i = 0; i < ndev; i++) {
        printf("GRABBED %s %s\n", devs[i].path, devs[i].name);
    }
    if (ndev == 0) {
        printf("ERR no dedicated power device\n");
        return 2;
    }

    struct pollfd pfds[MAX_DEVS + 1];
    /* index 0 watches stdin: when the app side of the pipe dies we get EOF/POLLHUP. */
    pfds[0].fd = STDIN_FILENO;
    pfds[0].events = POLLIN;
    pfds[0].revents = 0;
    for (int i = 0; i < ndev; i++) {
        pfds[i + 1].fd = devs[i].fd;
        pfds[i + 1].events = POLLIN;
        pfds[i + 1].revents = 0;
    }

    while (!g_stop) {
        int r = poll(pfds, ndev + 1, 1000);
        if (r < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (r == 0) continue;
        if (pfds[0].revents & (POLLHUP | POLLERR | POLLNVAL)) break;
        if (pfds[0].revents & POLLIN) {
            char tmp[64];
            ssize_t n = read(STDIN_FILENO, tmp, sizeof(tmp));
            if (n <= 0) break;
        }
        for (int i = 0; i < ndev; i++) {
            struct pollfd *pf = &pfds[i + 1];
            if (pf->revents & (POLLHUP | POLLERR | POLLNVAL)) { g_stop = 1; break; }
            if (!(pf->revents & POLLIN)) continue;
            struct input_event evs[64];
            ssize_t got;
            while ((got = read(devs[i].fd, evs, sizeof(evs))) > 0) {
                int n = (int)(got / (ssize_t)sizeof(struct input_event));
                for (int j = 0; j < n; j++) {
                    struct input_event *e = &evs[j];
                    if (e->type != EV_KEY) continue;
                    if (e->code != KEY_POWER) continue;
                    if (e->value == 1) printf("PWR DOWN\n");
                    else if (e->value == 0) printf("PWR UP\n");
                    else if (e->value == 2) printf("PWR REPEAT\n");
                }
                if (got < (ssize_t)sizeof(evs)) break;
            }
        }
    }

    for (int i = 0; i < ndev; i++) {
        ioctl(devs[i].fd, EVIOCGRAB, 0);
        close(devs[i].fd);
    }
    return 0;
}
