package com.batterymonitor.hyper.shizuku;

interface IShellService {
    // Executes a shell command with shell/root identity and caches stdout.
    // Returns the number of UTF-16 chars in the cached output (or -1 on error).
    int run(String command) = 1;

    // Returns a chunk of the cached output. Used because dumpsys output can exceed
    // the Binder transaction limit if returned in one call.
    String read(int offset, int length) = 2;

    // Shizuku destroys the user service with transaction code 16777115 (declared id + 1).
    void destroy() = 16777114;
}
