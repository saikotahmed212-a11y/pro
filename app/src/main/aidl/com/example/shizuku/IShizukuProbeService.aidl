package com.example.shizuku;

interface IShizukuProbeService {
    String runVerificationProbe();
    String execShellCommand(String command);
    void destroy();
}
