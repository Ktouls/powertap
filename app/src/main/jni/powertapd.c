/*
 * powertapd - root helper for PowerTap (double-press power key)
 *
 * Input side:
 * - Enumerates /dev/input/event* and grabs (EVIOCGRAB) devices dedicated to the
 *   power key (keys subset of {POWER, WAKEUP, SLEEP, POWER2}, no EV_ABS/EV_REL/EV_SW),
 *   so touchscreens and volume keys are never stolen from the system.
 * - Volume devices are opened as read-only observers.  A volume key held
 *   together with the power key (either direction, within CHORD_WINDOW_MS of the
 *   first key going down) emits CHORD, so the app can trigger a screenshot.
 *
 * Output side (fast path, no app_process startup):
 * - Opens /dev/uinput and creates a virtual keyboard named "powertap-virtual".
 *   Commands read from stdin:
 *     PWR     -> inject KEY_POWER (used for single-press lock / wake)
 *     SYSRQ   -> inject KEY_SYSRQ (system screenshot)
 *   The app gets "UINPUT OK" in the startup output; if uinput is unavailable it
 *   falls back to root "input keyevent".
 *
 * stdout protocol (line buffered):
 *   UINPUT OK | UINPUT ERR <msg>
 *   READY <grabbed power devices>
 *   GRABBED <path> <name>
 *   OBSERVE <path> <name>
 *   PWR DOWN | PWR UP | CHORD
 *   ERR ...
 *
 * Safety: an orphaned helper must never keep the power key grabbed forever:
 *   - PR_SET_PDEATHSIG kills us when the parent goes away
 *   - stdin EOF / POLLHUP (app side closed) exits
 *   - default SIGPIPE terminates us when writing to a dead pipe
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/inotify.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define MAX_DEVS 24
#define KIND_POWER 1
#define KIND_VOLUME 2
#define CHORD_WINDOW_MS 250
#define VOL_STALE_MS 5000

struct pdev {
    int fd;
    char path[64];
    char name[128];
    int kind;
};

static volatile sig_atomic_t g_stop = 0;
static int g_uinput = -1;
static int g_inotify = -1;
static char g_freeze_path[160];

/* --- keep the app process out of the OEM "quick freeze" (cgroup freezer) ---- */

static void setup_thaw_watch(const char *pid_s, const char *uid_s) {
    if (!pid_s || !uid_s) return;
    long pid = atol(pid_s);
    long uid = atol(uid_s);
    if (pid <= 0 || uid < 0) return;
    snprintf(g_freeze_path, sizeof(g_freeze_path),
             "/sys/fs/cgroup/apps/uid_%ld/pid_%ld/cgroup.freeze", uid, pid);
    if (access(g_freeze_path, F_OK) != 0) {
        g_freeze_path[0] = 0;
        return;
    }
    g_inotify = inotify_init1(IN_NONBLOCK | IN_CLOEXEC);
    if (g_inotify >= 0) {
        inotify_add_watch(g_inotify, g_freeze_path,
                          IN_MODIFY | IN_CLOSE_WRITE | IN_ATTRIB | IN_MOVE_SELF | IN_DELETE_SELF);
    }
}

static void thaw_app(void) {
    if (g_freeze_path[0] == 0) return;
    /* Read with O_RDONLY first: closing a file opened for writing fires IN_CLOSE_WRITE,
     * which would wake our own inotify watch in an endless loop. */
    char b[8] = {0};
    int fd = open(g_freeze_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    ssize_t n = read(fd, b, sizeof(b) - 1);
    close(fd);
    if (n > 0 && b[0] == '1') {
        int wfd = open(g_freeze_path, O_WRONLY | O_CLOEXEC);
        if (wfd < 0) return;
        if (write(wfd, "0", 1) == 1) {
            printf("THAW\n");
        }
        close(wfd);
    }
}

static void on_sig(int sig) {
    (void)sig;
    g_stop = 1;
}

static long now_ms(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long)ts.tv_sec * 1000L + ts.tv_nsec / 1000000L;
}

static int bit_is_set(const unsigned long *bits, int n) {
    return (int)((bits[n / (int)(8 * sizeof(long))] >> (n % (int)(8 * sizeof(long)))) & 1UL);
}

/* ---- uinput ---------------------------------------------------------------- */

static void setup_uinput(void) {
    int fd = open("/dev/uinput", O_RDWR | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) {
        printf("UINPUT ERR open: %s\n", strerror(errno));
        return;
    }
    if (ioctl(fd, UI_SET_EVBIT, EV_KEY) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_POWER) < 0 ||
        ioctl(fd, UI_SET_KEYBIT, KEY_SYSRQ) < 0) {
        printf("UINPUT ERR bits: %s\n", strerror(errno));
        close(fd);
        return;
    }
    struct uinput_setup usetup;
    memset(&usetup, 0, sizeof(usetup));
    snprintf(usetup.name, UINPUT_MAX_NAME_SIZE, "powertap-virtual");
    usetup.id.bustype = BUS_USB;
    usetup.id.vendor = 0x1209;
    usetup.id.product = 0x7074;
    usetup.id.version = 1;
    if (ioctl(fd, UI_DEV_SETUP, &usetup) < 0) {
        /* Older kernels (< 4.5): legacy uinput_user_dev layout. */
        struct uinput_user_dev udev;
        memset(&udev, 0, sizeof(udev));
        snprintf(udev.name, UINPUT_MAX_NAME_SIZE, "powertap-virtual");
        udev.id.bustype = BUS_USB;
        udev.id.vendor = 0x1209;
        udev.id.product = 0x7074;
        udev.id.version = 1;
        if (write(fd, &udev, sizeof(udev)) != (ssize_t)sizeof(udev)) {
            printf("UINPUT ERR legacy: %s\n", strerror(errno));
            close(fd);
            return;
        }
    }
    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        printf("UINPUT ERR create: %s\n", strerror(errno));
        close(fd);
        return;
    }
    g_uinput = fd;
    printf("UINPUT OK\n");
    /* Let InputReader pick up the new device before the first injection. */
    usleep(120000);
}

static void inject_key(int code) {
    if (g_uinput < 0) return;
    struct input_event ev[2];
    memset(ev, 0, sizeof(ev));
    ev[0].type = EV_KEY;
    ev[0].code = code;
    ev[0].value = 1;
    ev[1].type = EV_SYN;
    write(g_uinput, ev, sizeof(ev));
    usleep(40000);
    memset(ev, 0, sizeof(ev));
    ev[0].type = EV_KEY;
    ev[0].code = code;
    ev[0].value = 0;
    ev[1].type = EV_SYN;
    write(g_uinput, ev, sizeof(ev));
}

/* ---- input enumeration ----------------------------------------------------- */

/* Returns kind (KIND_POWER if grabbed, KIND_VOLUME if observed, 0 to skip). */
static int classify_and_prepare(int fd, const char *path, const char *name) {
    /* Never grab our own virtual keyboard or similar helper devices. */
    if (strstr(name, "powertap") != NULL) return 0;

    unsigned long evbits[(EV_MAX + 8 * sizeof(long)) / (8 * sizeof(long)) + 1];
    unsigned long keybits[(KEY_MAX + 8 * sizeof(long)) / (8 * sizeof(long)) + 1];
    memset(evbits, 0, sizeof(evbits));
    memset(keybits, 0, sizeof(keybits));

    if (ioctl(fd, EVIOCGBIT(0, sizeof(evbits)), evbits) < 0) return 0;
    if (!bit_is_set(evbits, EV_KEY)) return 0;
    if (ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keybits)), keybits) < 0) return 0;

    int has_abs = bit_is_set(evbits, EV_ABS) || bit_is_set(evbits, EV_REL) || bit_is_set(evbits, EV_SW);

    if (bit_is_set(keybits, KEY_POWER) && !has_abs) {
        int power_only = 1;
        for (int k = 0; k <= KEY_MAX; k++) {
            if (!bit_is_set(keybits, k)) continue;
            if (k == KEY_POWER || k == KEY_WAKEUP || k == KEY_SLEEP || k == KEY_POWER2) continue;
            power_only = 0;
            break;
        }
        if (power_only) {
            if (ioctl(fd, EVIOCGRAB, 1) == 0) {
                return KIND_POWER;
            }
            printf("ERR grab %s (%s): %s\n", path, name, strerror(errno));
            return 0;
        }
    }

    /* Volume observers: read only, never grabbed (volume keys keep working natively). */
    if (!has_abs && (bit_is_set(keybits, KEY_VOLUMEUP) || bit_is_set(keybits, KEY_VOLUMEDOWN))) {
        return KIND_VOLUME;
    }
    return 0;
}

int main(int argc, char **argv) {
    struct pdev devs[MAX_DEVS];
    int ndev = 0;
    int grabbed = 0;

    prctl(PR_SET_PDEATHSIG, SIGTERM);
    if (getppid() == 1) return 1;

    signal(SIGTERM, on_sig);
    signal(SIGINT, on_sig);
    signal(SIGHUP, on_sig);
    setvbuf(stdout, NULL, _IOLBF, 0);

    setup_uinput();
    if (argc >= 3) setup_thaw_watch(argv[1], argv[2]);

    DIR *dir = opendir("/dev/input");
    if (!dir) {
        printf("ERR opendir /dev/input: %s\n", strerror(errno));
        return 1;
    }
    struct dirent *de;
    while ((de = readdir(dir)) != NULL && ndev < MAX_DEVS) {
        if (strncmp(de->d_name, "event", 5) != 0) continue;
        char path[128];
        snprintf(path, sizeof(path), "/dev/input/%.64s", de->d_name);
        int fd = open(path, O_RDWR | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0) continue;
        char name[128] = {0};
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) < 0) snprintf(name, sizeof(name), "?");
        int kind = classify_and_prepare(fd, path, name);
        if (kind == 0) {
            close(fd);
            continue;
        }
        snprintf(devs[ndev].path, sizeof(devs[ndev].path), "%s", path);
        snprintf(devs[ndev].name, sizeof(devs[ndev].name), "%s", name);
        devs[ndev].fd = fd;
        devs[ndev].kind = kind;
        if (kind == KIND_POWER) grabbed++;
        ndev++;
    }
    closedir(dir);

    printf("READY %d\n", grabbed);
    for (int i = 0; i < ndev; i++) {
        printf("%s %s %s\n", devs[i].kind == KIND_POWER ? "GRABBED" : "OBSERVE",
               devs[i].path, devs[i].name);
    }
    if (grabbed == 0) {
        printf("ERR no dedicated power device\n");
        return 2;
    }

    struct pollfd pfds[MAX_DEVS + 2];
    int nfds = 0;
    pfds[nfds].fd = STDIN_FILENO;
    pfds[nfds].events = POLLIN;
    pfds[nfds].revents = 0;
    nfds++;
    for (int i = 0; i < ndev; i++) {
        pfds[nfds].fd = devs[i].fd;
        pfds[nfds].events = POLLIN;
        pfds[nfds].revents = 0;
        nfds++;
    }
    int ino_idx = -1;
    if (g_inotify >= 0) {
        pfds[nfds].fd = g_inotify;
        pfds[nfds].events = POLLIN;
        pfds[nfds].revents = 0;
        ino_idx = nfds;
        nfds++;
    }
    thaw_app();

    int vol_mask = 0;          /* bit0 = vol up, bit1 = vol down */
    long vol_down_ms = 0;      /* when the current volume hold started */
    long vol_last_ms = 0;      /* last volume key activity (release watchdog) */
    int power_down = 0;
    long power_down_ms = 0;
    int chord = 0;
    char inbuf[256];
    int inlen = 0;

    while (!g_stop) {
        int r = poll(pfds, nfds, 1000);
        if (r < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (ino_idx >= 0 && (pfds[ino_idx].revents & POLLIN)) {
            char tmp[256];
            while (read(g_inotify, tmp, sizeof(tmp)) > 0) {}
        }
        thaw_app();
        if (r == 0) continue;

        if (pfds[0].revents & (POLLHUP | POLLERR | POLLNVAL)) break;
        if (pfds[0].revents & POLLIN) {
            ssize_t n = read(STDIN_FILENO, inbuf + inlen, sizeof(inbuf) - 1 - (size_t)inlen);
            if (n <= 0) break;
            inlen += (int)n;
            inbuf[inlen] = 0;
            char *nl;
            while ((nl = strchr(inbuf, '\n')) != NULL) {
                *nl = 0;
                if (strcmp(inbuf, "PWR") == 0) {
                    inject_key(KEY_POWER);
                } else if (strcmp(inbuf, "SYSRQ") == 0) {
                    inject_key(KEY_SYSRQ);
                }
                int rem = inlen - (int)(nl + 1 - inbuf);
                memmove(inbuf, nl + 1, (size_t)rem);
                inlen = rem;
                inbuf[inlen] = 0;
            }
            if (inlen >= (int)sizeof(inbuf) - 1) inlen = 0;
        }

        for (int i = 0; i < ndev; i++) {
            struct pollfd *pf = &pfds[i + 1];
            if (pf->revents & (POLLHUP | POLLERR | POLLNVAL)) {
                g_stop = 1;
                break;
            }
            if (!(pf->revents & POLLIN)) continue;
            struct input_event evs[64];
            ssize_t got;
            while ((got = read(devs[i].fd, evs, sizeof(evs))) > 0) {
                int n = (int)(got / (ssize_t)sizeof(struct input_event));
                for (int j = 0; j < n; j++) {
                    struct input_event *e = &evs[j];
                    if (e->type != EV_KEY) continue;

                    if (devs[i].kind == KIND_POWER && e->code == KEY_POWER) {
                        if (e->value == 1) {
                            if (chord) continue;
                            long now = now_ms();
                            if (vol_mask != 0 && now - vol_down_ms <= CHORD_WINDOW_MS) {
                                chord = 1;
                                power_down = 1;
                                power_down_ms = now;
                                printf("CHORD\n");
                            } else {
                                power_down = 1;
                                power_down_ms = now;
                                printf("PWR DOWN\n");
                            }
                        } else if (e->value == 0) {
                            power_down = 0;
                            if (chord) {
                                chord = 0;
                            } else {
                                printf("PWR UP\n");
                            }
                        }
                    } else if (devs[i].kind == KIND_VOLUME &&
                               (e->code == KEY_VOLUMEUP || e->code == KEY_VOLUMEDOWN)) {
                        int bitv = (e->code == KEY_VOLUMEUP) ? 1 : 2;
                        long now = now_ms();
                        if (e->value == 1) {
                            if (vol_mask == 0) vol_down_ms = now;
                            vol_mask |= bitv;
                            vol_last_ms = now;
                            if (!chord && power_down && now - power_down_ms <= CHORD_WINDOW_MS) {
                                chord = 1;
                                printf("CHORD\n");
                            }
                        } else if (e->value == 0) {
                            vol_mask &= ~bitv;
                            vol_last_ms = now;
                        }
                    }
                }
                if (got < (ssize_t)sizeof(evs)) break;
            }
        }

        /* Recover from a missed volume release (e.g. device went away mid-press). */
        if (vol_mask != 0 && vol_last_ms != 0 && now_ms() - vol_last_ms > VOL_STALE_MS) {
            vol_mask = 0;
        }
    }

    for (int i = 0; i < ndev; i++) {
        if (devs[i].kind == KIND_POWER) ioctl(devs[i].fd, EVIOCGRAB, 0);
        close(devs[i].fd);
    }
    if (g_inotify >= 0) close(g_inotify);
    if (g_uinput >= 0) {
        ioctl(g_uinput, UI_DEV_DESTROY);
        close(g_uinput);
    }
    return 0;
}
