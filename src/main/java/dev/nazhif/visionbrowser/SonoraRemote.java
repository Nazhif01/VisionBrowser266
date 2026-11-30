package dev.nazhif.visionbrowser;

import net.minecraft.client.Minecraft;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/**
 * Mirrors the Sonora desktop window into a texture and forwards mouse / keyboard to it.
 * A PowerShell helper (PrintWindow + PostMessage) does the Windows part; frames come back as
 * length-prefixed JPEGs on stdout, commands go in on stdin.
 */
final class SonoraRemote {
    static final FrameTexture TEX = new FrameTexture("sonora");
    private static Process proc;
    private static Thread reader;
    private static volatile OutputStream stdin;
    private static volatile String status = "Not started";
    private static volatile boolean running;
    private static volatile long lastFrame;

    private static final String SCRIPT = String.join("\n",
        "param([string]$Name,[string]$Exe,[int]$Fps,[int]$Quality,[int]$MaxW)",
        "$ErrorActionPreference='Stop'",
        "Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'",
        "using System; using System.Runtime.InteropServices; using System.Drawing; using System.Drawing.Imaging; using System.Drawing.Drawing2D; using System.IO;",
        "public static class W {",
        " [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L,T,R,B; }",
        " [DllImport(\"user32.dll\")] public static extern bool GetClientRect(IntPtr h, out RECT r);",
        " [DllImport(\"user32.dll\")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint f);",
        " [DllImport(\"user32.dll\")] public static extern bool PostMessage(IntPtr h, uint m, IntPtr w, IntPtr l);",
        " [DllImport(\"user32.dll\")] public static extern bool IsIconic(IntPtr h);",
        " [DllImport(\"user32.dll\")] public static extern bool ShowWindow(IntPtr h, int c);",
        " [DllImport(\"user32.dll\")] public static extern bool SetProcessDPIAware();",
        " public static IntPtr Pack(int x,int y){ return (IntPtr)((y<<16)|(x&0xFFFF)); }",
        " public static byte[] Grab(IntPtr h, int maxW, long q){",
        "  RECT r; GetClientRect(h, out r); int w=r.R-r.L, hh=r.B-r.T; if(w<8||hh<8) return null;",
        "  using(Bitmap b=new Bitmap(w,hh)){ using(Graphics g=Graphics.FromImage(b)){ IntPtr dc=g.GetHdc(); PrintWindow(h,dc,3); g.ReleaseHdc(dc);} ",
        "   Bitmap o=b; int nw=w, nh=hh; if(w>maxW){ nw=maxW; nh=(int)((long)hh*maxW/w); o=new Bitmap(nw,nh); using(Graphics g2=Graphics.FromImage(o)){ g2.InterpolationMode=InterpolationMode.Bilinear; g2.DrawImage(b,0,0,nw,nh);} }",
        "   ImageCodecInfo codec=null; foreach(ImageCodecInfo c in ImageCodecInfo.GetImageEncoders()) if(c.MimeType==\"image/jpeg\") codec=c;",
        "   EncoderParameters ep=new EncoderParameters(1); ep.Param[0]=new EncoderParameter(System.Drawing.Imaging.Encoder.Quality,q);",
        "   using(MemoryStream ms=new MemoryStream()){ o.Save(ms,codec,ep); if(o!=b) o.Dispose(); return ms.ToArray(); } } }",
        " public static int ClientW(IntPtr h){ RECT r; GetClientRect(h,out r); return r.R-r.L; }",
        " public static int ClientH(IntPtr h){ RECT r; GetClientRect(h,out r); return r.B-r.T; }",
        "}",
        "'@",
        "[void][W]::SetProcessDPIAware()",
        "function FindWin(){ foreach($p in [Diagnostics.Process]::GetProcesses()){ if($p.ProcessName -like \"*$Name*\" -and $p.MainWindowHandle -ne 0){ return $p.MainWindowHandle } } return [IntPtr]::Zero }",
        "$h=FindWin",
        "if($h -eq [IntPtr]::Zero -and $Exe -eq ''){ $dirs=@([Environment]::GetFolderPath('Programs'),[Environment]::GetFolderPath('CommonPrograms'),[Environment]::GetFolderPath('Desktop')); foreach($d in $dirs){ if($d -and (Test-Path $d)){ $f=Get-ChildItem -Path $d -Filter 'Sonora*.lnk' -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1; if($f){ $Exe=$f.FullName; break } } } }",
        "if($h -eq [IntPtr]::Zero -and $Exe -ne ''){ Start-Process -FilePath $Exe | Out-Null; for($i=0;$i -lt 60 -and $h -eq [IntPtr]::Zero;$i++){ Start-Sleep -Milliseconds 500; $h=FindWin } }",
        "if($h -eq [IntPtr]::Zero){ [Console]::Error.WriteLine('NOWINDOW'); exit 2 }",
        "$out=[Console]::OpenStandardOutput()",
        "$inp=[Console]::In",
        "$task=$inp.ReadLineAsync()",
        "$delay=[int](1000/[Math]::Max(1,$Fps))",
        "while($true){",
        " while($task.IsCompleted){",
        "  $line=$task.Result; if($null -eq $line){ exit 0 }",
        "  $t=$line.Split(' ')",
        "  try{",
        "   $cw=[W]::ClientW($h); $ch=[W]::ClientH($h)",
        "   switch($t[0]){",
        "    'm' { [void][W]::PostMessage($h,0x200,[IntPtr]0,[W]::Pack([int]($t[1]*$cw),[int]($t[2]*$ch))) }",
        "    'd' { $m=@{1=0x201;2=0x207;3=0x204}[[int]$t[3]]; [void][W]::PostMessage($h,$m,[IntPtr]1,[W]::Pack([int]($t[1]*$cw),[int]($t[2]*$ch))) }",
        "    'u' { $m=@{1=0x202;2=0x208;3=0x205}[[int]$t[3]]; [void][W]::PostMessage($h,$m,[IntPtr]0,[W]::Pack([int]($t[1]*$cw),[int]($t[2]*$ch))) }",
        "    'w' { $d=[int]$t[3]*120; [void][W]::PostMessage($h,0x20A,[IntPtr]($d -shl 16),[W]::Pack([int]($t[1]*$cw),[int]($t[2]*$ch))) }",
        "    'k' { $m= if($t[2] -eq '1'){0x100}else{0x101}; [void][W]::PostMessage($h,$m,[IntPtr][int]$t[1],[IntPtr]1) }",
        "    'c' { [void][W]::PostMessage($h,0x102,[IntPtr][int]$t[1],[IntPtr]1) }",
        "    'q' { exit 0 }",
        "   }",
        "  }catch{}",
        "  $task=$inp.ReadLineAsync()",
        " }",
        " if(-not [W]::IsIconic($h)){",
        "  $jpg=[W]::Grab($h,$MaxW,$Quality)",
        "  if($jpg -ne $null){ $len=[BitConverter]::GetBytes([int]$jpg.Length); [Array]::Reverse($len); $out.Write($len,0,4); $out.Write($jpg,0,$jpg.Length); $out.Flush() }",
        " } else { [void][W]::ShowWindow($h,4) }",
        " Start-Sleep -Milliseconds $delay",
        "}");

    static String status() { return status; }
    static boolean connected() { return running && System.currentTimeMillis() - lastFrame < 3000; }

    static String findExe() {
        if (!VisionSettings.sonoraPath.isBlank() && Files.exists(Path.of(VisionSettings.sonoraPath))) return VisionSettings.sonoraPath;
        String[] roots = { System.getenv("LOCALAPPDATA"), System.getenv("ProgramFiles"), System.getenv("ProgramFiles(x86)") };
        String[] rel = { "Sonora\\Sonora.exe", "Programs\\Sonora\\Sonora.exe", "Programs\\sonora\\sonora.exe", "sonora\\sonora.exe", "Sonora\\sonora.exe" };
        for (String r : roots) {
            if (r == null) continue;
            for (String x : rel) { Path p = Path.of(r, x); if (Files.exists(p)) return p.toString(); }
        }
        return "";
    }

    static synchronized void start() {
        if (running && proc != null && proc.isAlive()) return;
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) { status = "Windows only"; return; }
        try {
            Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("config");
            Files.createDirectories(dir);
            Path ps = dir.resolve("visionbrowser-sonora.ps1");
            Files.writeString(ps, SCRIPT, StandardCharsets.UTF_8);
            ProcessBuilder pb = new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", ps.toString(),
                "-Name", "sonora", "-Exe", findExe(), "-Fps", String.valueOf(VisionSettings.sonoraFps),
                "-Quality", String.valueOf(VisionSettings.sonoraQuality), "-MaxW", String.valueOf(VisionSettings.sonoraMaxWidth));
            pb.redirectError(dir.resolve("visionbrowser-sonora.log").toFile());
            proc = pb.start();
            stdin = proc.getOutputStream();
            running = true;
            status = "Starting Sonora...";
            final Process p = proc;
            reader = new Thread(() -> readLoop(p), "VisionSonora");
            reader.setDaemon(true);
            reader.start();
        } catch (Exception e) {
            status = "Failed: " + e.getMessage();
            running = false;
        }
    }

    private static void readLoop(Process p) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(p.getInputStream(), 1 << 16))) {
            while (true) {
                int len = in.readInt();
                if (len <= 0 || len > 20_000_000) break;
                byte[] b = new byte[len];
                in.readFully(b);
                BufferedImage bi = ImageIO.read(new ByteArrayInputStream(b));
                if (bi != null) { TEX.push(bi); lastFrame = System.currentTimeMillis(); status = "Connected"; }
            }
        } catch (Exception ignored) { }
        running = false;
        status = "Sonora window not found - open Sonora first (or set sonoraPath in config)";
        try {
            Path log = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("visionbrowser-sonora.log");
            String t = Files.exists(log) ? Files.readString(log).trim() : "";
            if (!t.isEmpty() && !t.contains("NOWINDOW")) status = "Helper error: " + t.lines().findFirst().orElse("").substring(0, Math.min(90, t.lines().findFirst().orElse("").length()));
        } catch (Exception ignored) { }
    }

    static synchronized void stop() {
        send("q");
        running = false;
        Process p = proc;
        if (p != null) p.destroy();
        proc = null;
    }

    static void send(String line) {
        OutputStream o = stdin;
        if (o == null) return;
        try { o.write((line + "\n").getBytes(StandardCharsets.UTF_8)); o.flush(); } catch (IOException ignored) { }
    }

    // normalised coordinates 0..1 inside the picture
    static void move(double x, double y) { send("m " + x + " " + y); }
    static void down(double x, double y, int btn) { send("d " + x + " " + y + " " + btn); }
    static void up(double x, double y, int btn) { send("u " + x + " " + y + " " + btn); }
    static void wheel(double x, double y, int dir) { send("w " + x + " " + y + " " + dir); }
    static void key(int vk, boolean down) { send("k " + vk + " " + (down ? 1 : 0)); }
    static void typed(int cp) { send("c " + cp); }
}
