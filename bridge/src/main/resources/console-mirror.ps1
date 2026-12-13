# Attaches to another process's console (a terminal open on this computer) so the phone can see and type into it.
# Out: one JSON line per screen change: {"cols","rows","lines":[...],"x","y"} (the visible window, cursor in it).
# In:  one line per keystroke batch, base64 of UTF-8 text; escape sequences for arrows etc. become key presses.
param([int]$TargetPid)
$ErrorActionPreference = 'Stop'
Add-Type -TypeDefinition @'
using System;
using System.IO;
using System.Text;
using System.Threading;
using System.Collections.Generic;
using System.Runtime.InteropServices;

public static class Mirror {
    [StructLayout(LayoutKind.Sequential)] struct COORD { public short X, Y; }
    [StructLayout(LayoutKind.Sequential)] struct RECT { public short L, T, R, B; }
    [StructLayout(LayoutKind.Sequential)] struct INFO { public COORD Size, Cursor; public ushort Attr; public RECT Win; public COORD Max; }
    [StructLayout(LayoutKind.Explicit, CharSet = CharSet.Unicode)] struct KEY {
        [FieldOffset(0)] public ushort Type;
        [FieldOffset(4)] public int Down; [FieldOffset(8)] public ushort Repeat; [FieldOffset(10)] public ushort Vk;
        [FieldOffset(12)] public ushort Scan; [FieldOffset(14)] public char Ch; [FieldOffset(16)] public uint State;
    }
    [DllImport("kernel32")] static extern bool FreeConsole();
    [DllImport("kernel32")] static extern bool AttachConsole(uint pid);
    [DllImport("kernel32", CharSet = CharSet.Unicode, SetLastError = true)]
    static extern IntPtr CreateFile(string name, uint access, uint share, IntPtr sec, uint disp, uint flags, IntPtr tmpl);
    [DllImport("kernel32")] static extern bool GetConsoleScreenBufferInfo(IntPtr h, out INFO i);
    [DllImport("kernel32", CharSet = CharSet.Unicode)]
    static extern bool ReadConsoleOutputCharacter(IntPtr h, StringBuilder s, uint n, COORD at, out uint read);
    [DllImport("kernel32", CharSet = CharSet.Unicode)]
    static extern bool WriteConsoleInput(IntPtr h, KEY[] recs, uint n, out uint written);

    static IntPtr Open(string name) { return CreateFile(name, 0xC0000000, 3, IntPtr.Zero, 3, 0, IntPtr.Zero); }

    static void Key(List<KEY> k, ushort vk, char ch, uint state) {
        foreach (int down in new[] { 1, 0 }) k.Add(new KEY { Type = 1, Down = down, Repeat = 1, Vk = vk, Ch = ch, State = state });
    }

    // Terminal input (what xterm.js sends) as console key presses.
    static KEY[] Keys(string s) {
        var k = new List<KEY>();
        var seqs = new Dictionary<string, ushort> {
            {"\u001b[A",0x26},{"\u001b[B",0x28},{"\u001b[C",0x27},{"\u001b[D",0x25},{"\u001b[H",0x24},{"\u001b[F",0x23},
            {"\u001bOA",0x26},{"\u001bOB",0x28},{"\u001bOC",0x27},{"\u001bOD",0x25},{"\u001b[3~",0x2E},{"\u001b[5~",0x21},{"\u001b[6~",0x22},
        };
        for (int i = 0; i < s.Length; i++) {
            bool hit = false;
            foreach (var e in seqs) if (string.CompareOrdinal(s, i, e.Key, 0, e.Key.Length) == 0) { Key(k, e.Value, '\0', 0x100); i += e.Key.Length - 1; hit = true; break; }
            if (hit) continue;
            char c = s[i];
            if (c == '\r' || c == '\n') Key(k, 0x0D, '\r', 0);
            else if (c == '\u007f' || c == '\b') Key(k, 0x08, '\b', 0);
            else if (c == '\t') Key(k, 0x09, '\t', 0);
            else if (c == '\u001b') Key(k, 0x1B, '\u001b', 0);
            else if (c < ' ') Key(k, (ushort)(c + 64), c, 0x8);          // Ctrl+letter
            else Key(k, 0, c, 0);
        }
        return k.ToArray();
    }

    static string Esc(string s) {
        var b = new StringBuilder();
        foreach (char c in s) { if (c == '"' || c == '\\') b.Append('\\').Append(c); else if (c < ' ') b.Append(' '); else b.Append(c); }
        return b.ToString();
    }

    public static int Run(int pid) {
        var stdout = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true };
        var stdin = new StreamReader(Console.OpenStandardInput(), Encoding.UTF8);
        FreeConsole();
        if (!AttachConsole((uint)pid)) { stdout.WriteLine("{\"error\":\"can't attach to that terminal\"}"); return 2; }
        IntPtr hIn = Open("CONIN$"), hOut = Open("CONOUT$");
        new Thread(() => {
            string line;
            while ((line = stdin.ReadLine()) != null) {
                var recs = Keys(Encoding.UTF8.GetString(Convert.FromBase64String(line)));
                uint n; if (recs.Length > 0) WriteConsoleInput(hIn, recs, (uint)recs.Length, out n);
            }
            Environment.Exit(0); // the phone left
        }) { IsBackground = true }.Start();
        string last = null;
        while (true) {
            INFO i;
            if (!GetConsoleScreenBufferInfo(hOut, out i)) {
                // A console shell can swap buffers (vim, less): reopen; if that fails too, the terminal is gone.
                hOut = Open("CONOUT$");
                if (!GetConsoleScreenBufferInfo(hOut, out i)) { stdout.WriteLine("{\"closed\":true}"); return 0; }
            }
            int cols = i.Win.R - i.Win.L + 1, rows = i.Win.B - i.Win.T + 1;
            var json = new StringBuilder("{\"cols\":" + cols + ",\"rows\":" + rows + ",\"x\":" + (i.Cursor.X - i.Win.L) + ",\"y\":" + (i.Cursor.Y - i.Win.T) + ",\"lines\":[");
            var sb = new StringBuilder(cols + 1);
            for (int r = 0; r < rows; r++) {
                uint read; sb.Length = 0; sb.Capacity = cols + 1;
                ReadConsoleOutputCharacter(hOut, sb, (uint)cols, new COORD { X = i.Win.L, Y = (short)(i.Win.T + r) }, out read);
                if (r > 0) json.Append(',');
                json.Append('"').Append(Esc(sb.ToString(0, Math.Min((int)read, sb.Length)).TrimEnd())).Append('"');
            }
            var now = json.Append("]}").ToString();
            if (now != last) { stdout.WriteLine(now); last = now; }
            Thread.Sleep(150);
        }
    }
}
'@
exit [Mirror]::Run($TargetPid)
