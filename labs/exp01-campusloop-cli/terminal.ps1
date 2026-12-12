<# 本次控制台的能力检测；不下载字体、不修改注册表或用户配置。 #>
if (-not ('CampusLoop.NativeConsole' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
namespace CampusLoop {
    public static class NativeConsole {
        [StructLayout(LayoutKind.Sequential)]
        public struct Coord { public short X; public short Y; }
        [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)]
        public struct FontInfo {
            public uint cbSize, nFont;
            public Coord dwFontSize;
            public int FontFamily, FontWeight;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst=32)] public string FaceName;
        }
        [StructLayout(LayoutKind.Sequential, CharSet=CharSet.Unicode)]
        private struct KeyEvent {
            public int Down;
            public ushort Repeat, VirtualKey, Scan;
            public char Character;
            public uint State;
        }
        [StructLayout(LayoutKind.Explicit, CharSet=CharSet.Unicode)]
        private struct InputRecord {
            [FieldOffset(0)] public ushort Type;
            [FieldOffset(4)] public KeyEvent Key;
        }
        [DllImport("kernel32.dll")] public static extern IntPtr GetStdHandle(int handle);
        [DllImport("kernel32.dll")] public static extern bool GetConsoleMode(IntPtr handle, out uint mode);
        [DllImport("kernel32.dll")] public static extern bool SetConsoleMode(IntPtr handle, uint mode);
        [DllImport("kernel32.dll")] private static extern bool GetNumberOfConsoleInputEvents(IntPtr handle, out uint count);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)]
        private static extern bool PeekConsoleInputW(IntPtr handle, [Out] InputRecord[] records, uint count, out uint read);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)]
        private static extern bool ReadConsoleInputW(IntPtr handle, [Out] InputRecord[] records, uint count, out uint read);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)]
        private static extern bool WriteConsoleInputW(IntPtr handle, InputRecord[] records, uint count, out uint written);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)]
        static extern bool GetCurrentConsoleFontEx(IntPtr handle, bool maximum, ref FontInfo font);
        [DllImport("kernel32.dll", CharSet=CharSet.Unicode)]
        static extern bool SetCurrentConsoleFontEx(IntPtr handle, bool maximum, ref FontInfo font);
        [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr window);
        [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr window, IntPtr dc);
        [DllImport("gdi32.dll", CharSet=CharSet.Unicode)]
        static extern IntPtr CreateFontW(int height, int width, int escape, int orientation,
            int weight, uint italic, uint underline, uint strike, uint charset,
            uint output, uint clip, uint quality, uint pitch, string face);
        [DllImport("gdi32.dll")] static extern IntPtr SelectObject(IntPtr dc, IntPtr value);
        [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr value);
        [DllImport("gdi32.dll", CharSet=CharSet.Unicode)]
        static extern uint GetGlyphIndicesW(IntPtr dc, string text, int length, ushort[] glyphs, uint flags);
        [DllImport("gdi32.dll", CharSet=CharSet.Unicode)]
        static extern int GetTextFaceW(IntPtr dc, int length, StringBuilder text);

        public static FontInfo ReadFont() {
            FontInfo font = new FontInfo();
            font.cbSize = (uint)Marshal.SizeOf(typeof(FontInfo));
            if (!GetCurrentConsoleFontEx(GetStdHandle(-11), false, ref font))
                throw new InvalidOperationException("Console font unavailable");
            return font;
        }
        public static bool RestoreFont(FontInfo font) {
            return SetCurrentConsoleFontEx(GetStdHandle(-11), false, ref font);
        }
        // DA1 must advertise Sixel (feature 4), and CSI 16 t must supply real
        // pixel cell dimensions. Terminal names or an installed app are not proof.
        // Only complete query replies are removed; keyboard events are restored.
        public static string GraphicsProbeSummary { get; private set; }
        public static int[] ProbeGraphics(int timeoutMilliseconds) {
            GraphicsProbeSummary="checking";
            IntPtr input=GetStdHandle(-10);
            uint mode, count, read;
            if (!GetConsoleMode(input,out mode) || !GetNumberOfConsoleInputEvents(input,out count)) {
                GraphicsProbeSummary="input unavailable"; return null;
            }
            if (count>0) {
                InputRecord[] pending=new InputRecord[count];
                if (!PeekConsoleInputW(input,pending,count,out read)) return null;
                foreach (InputRecord record in pending)
                    if (record.Type==1 && record.Key.Down!=0 && record.Key.Character!='\0') {
                        GraphicsProbeSummary="keyboard input pending"; return null;
                    }
            }
            List<InputRecord> received=new List<InputRecord>();
            StringBuilder text=new StringBuilder();
            List<int> characterRecords=new List<int>();
            Regex attributes=new Regex("\\x1b\\[\\?([0-9;]+)c");
            Regex cells=new Regex("\\x1b\\[6;([0-9]+);([0-9]+)t");
            try {
                Console.Out.Write("\x1b[c\x1b[16t");
                Console.Out.Flush();
                Stopwatch timer=Stopwatch.StartNew();
                while (timer.ElapsedMilliseconds<Math.Max(50,Math.Min(500,timeoutMilliseconds))) {
                    if (GetNumberOfConsoleInputEvents(input,out count) && count>0) {
                        InputRecord[] batch=new InputRecord[Math.Min(count,4096U)];
                        if (!ReadConsoleInputW(input,batch,(uint)batch.Length,out read)) break;
                        for (int index=0;index<read;index++) {
                            InputRecord record=batch[index];
                            int recordIndex=received.Count;
                            received.Add(record);
                            if (record.Type==1 && record.Key.Down!=0 && record.Key.Character!='\0') {
                                for (int repeat=0;repeat<Math.Max(1,(int)record.Key.Repeat);repeat++) {
                                    text.Append(record.Key.Character);
                                    characterRecords.Add(recordIndex);
                                }
                            }
                        }
                        if (attributes.IsMatch(text.ToString()) && cells.IsMatch(text.ToString())) break;
                    } else { Thread.Sleep(5); }
                }
                Match da=attributes.Match(text.ToString()), size=cells.Match(text.ToString());
                GraphicsProbeSummary="DA="+(da.Success?da.Groups[1].Value:"none")
                    +"; cell="+(size.Success?size.Groups[2].Value+"x"+size.Groups[1].Value:"none")
                    +"; events="+received.Count;
                bool sixel=false;
                if (da.Success) foreach (string feature in da.Groups[1].Value.Split(';'))
                    if (feature=="4") sixel=true;
                int height, width;
                if (sixel && size.Success && Int32.TryParse(size.Groups[1].Value,out height)
                    && Int32.TryParse(size.Groups[2].Value,out width)
                    && height>=8 && height<=100 && width>=4 && width<=100) return new int[] {width,height};
                return null;
            } catch { return null; }
            finally {
                bool[] reply=new bool[received.Count];
                foreach (Regex expression in new Regex[] {attributes,cells}) {
                    foreach (Match match in expression.Matches(text.ToString())) {
                        for (int index=match.Index;index<match.Index+match.Length;index++)
                            reply[characterRecords[index]]=true;
                    }
                }
                List<InputRecord> restore=new List<InputRecord>();
                for (int index=0;index<received.Count;index++) {
                    if (reply[index]) continue;
                    // A matching key-up event belongs to the removed report too.
                    if (index>0 && reply[index-1] && received[index].Type==1
                        && received[index].Key.Down==0 && received[index].Key.Character==received[index-1].Key.Character) continue;
                    restore.Add(received[index]);
                }
                // Keep any later input after the keyboard events observed during probing.
                if (restore.Count>0 && GetNumberOfConsoleInputEvents(input,out count) && count>0) {
                    InputRecord[] later=new InputRecord[count];
                    if (ReadConsoleInputW(input,later,count,out read))
                        for (int index=0;index<read;index++) restore.Add(later[index]);
                }
                if (restore.Count>0) {
                    uint written;
                    WriteConsoleInputW(input,restore.ToArray(),(uint)restore.Count,out written);
                }
            }
        }
        public static bool FaceSupportsFineArt(string face) {
            IntPtr dc=IntPtr.Zero, font=IntPtr.Zero, previous=IntPtr.Zero;
            try {
                dc=GetDC(IntPtr.Zero);
                font=CreateFontW(18,0,0,0,400,0,0,0,1,0,0,0,0,face);
                if (dc==IntPtr.Zero || font==IntPtr.Zero) return false;
                previous=SelectObject(dc,font);
                if (previous==IntPtr.Zero || previous==new IntPtr(-1)) return false;
                StringBuilder actual=new StringBuilder(64);
                GetTextFaceW(dc,actual.Capacity,actual);
                if (!String.Equals(actual.ToString(),face,StringComparison.OrdinalIgnoreCase)) return false;
                char[] sample=new char[258];
                for (int i=0;i<255;i++) sample[i]=(char)(0x2801+i);
                // 像素标题需要三个半高/实心块，和纸箱点阵一起验证后才能使用。
                sample[255]='\u2580'; sample[256]='\u2584'; sample[257]='\u2588';
                ushort[] indices=new ushort[sample.Length];
                uint result=GetGlyphIndicesW(dc,new string(sample),sample.Length,indices,1);
                if (result==UInt32.MaxValue) return false;
                foreach (ushort index in indices) if (index==0xffff || index==0) return false;
                return true;
            } finally {
                if (previous!=IntPtr.Zero && previous!=new IntPtr(-1)) SelectObject(dc,previous);
                if (font!=IntPtr.Zero) DeleteObject(font);
                if (dc!=IntPtr.Zero) ReleaseDC(IntPtr.Zero,dc);
            }
        }
        public static bool SupportsFineArt() {
            try {
                // A width-zero font is a ConPTY compatibility placeholder, not
                // the font actually used by the modern terminal's renderer.
                // Require working VT output and the installed symbol glyphs.
                FontInfo current=ReadFont();
                uint mode;
                bool virtualFont=current.dwFontSize.X==0
                    && GetConsoleMode(GetStdHandle(-11),out mode) && (mode&4)!=0;
                if ((!String.IsNullOrEmpty(Environment.GetEnvironmentVariable("WT_SESSION"))
                    || String.Equals(Environment.GetEnvironmentVariable("TERM_PROGRAM"),"vscode",StringComparison.OrdinalIgnoreCase)
                    || virtualFont)
                    && FaceSupportsFineArt("Segoe UI Symbol")) return true;
                return FaceSupportsFineArt(current.FaceName);
            } catch { return false; }
        }
        public static bool TryPreviewFont() {
            FontInfo old=ReadFont();
            foreach (string face in new string[] {"Cascadia Mono","Cascadia Code"}) {
                if (!FaceSupportsFineArt(face)) continue;
                FontInfo chosen=old;
                chosen.FaceName=face;
                chosen.nFont=0;
                chosen.dwFontSize.X=0;
                chosen.FontFamily=54;
                chosen.FontWeight=400;
                if (RestoreFont(chosen) && SupportsFineArt()) return true;
                RestoreFont(old);
            }
            return false;
        }
    }
}
'@
}
