using System;
using System.Runtime.InteropServices;

// 使用Windows .NET Framework编译，供Windows PowerShell和PowerShell共用。
public static class LabGateConsoleMode {
    [DllImport("kernel32.dll")] public static extern IntPtr GetStdHandle(int n);
    [DllImport("kernel32.dll")] public static extern bool GetConsoleMode(IntPtr h, out uint mode);
    [DllImport("kernel32.dll")] public static extern bool SetConsoleMode(IntPtr h, uint mode);
}
