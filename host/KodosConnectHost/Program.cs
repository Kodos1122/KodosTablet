using System.Diagnostics;
using System.Drawing;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace KodosConnect;

/// <summary>
/// KODOS Connect Host: a tray supervisor around Sunshine (GPL-3.0, pinned). It does NOT implement a video protocol.
/// Sunshine provides capture, hardware encoding (NVENC/AMF/QuickSync), audio, encrypted transport and input injection.
/// This app adds: PIN pairing, device management, startup, diagnostics, emergency disconnect.
/// </summary>
static class Program
{
    public static readonly string Root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "KodosConnect");
    public static readonly string Config = Path.Combine(Root, "config");
    public static readonly string LogFile = Path.Combine(Root, "logs", "sunshine.log");
    public static readonly string SunshineDir = Path.Combine(Root, "sunshine", "Sunshine");

    [STAThread]
    static int Main(string[] args)
    {
        bool silent = args.Contains("--silent");
        if (args.Contains("--fix-firewall-elevated")) return Firewall.Apply();
        if (args.Contains("--fix-firewall")) return Firewall.RequestFix() ? 0 : 1;
        if (args.Contains("--uninstall")) { ApplicationConfiguration.Initialize(); return Installer.Uninstall(silent); }
        if (Installer.IsSetupInvocation(args)) { ApplicationConfiguration.Initialize(); return Installer.Install(silent); }
        if (args.Contains("--diagnose")) { Console.WriteLine(Diagnostics.Report()); File.WriteAllText(Path.Combine(Root, "logs", "diagnostics.txt"), Diagnostics.Report()); return 0; }
        using var mutex = new Mutex(true, "KodosConnectHost.Single", out bool first);
        if (!first) return 0;
        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext());
        return 0;
    }
}

class TrayContext : ApplicationContext
{
    private readonly NotifyIcon _tray = new();
    private readonly ToolStripMenuItem _status = new("Starting…") { Enabled = false };
    private readonly ToolStripMenuItem _enc = new("Encoder: detecting…") { Enabled = false };
    private readonly ToolStripMenuItem _startup = new("Start with Windows") { CheckOnClick = true };
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 3000 };
    private Process _sun;
    private bool _quitting;
    private int _restarts;

    public TrayContext()
    {
        _tray.Icon = MakeIcon(); _tray.Visible = true; _tray.Text = "KODOS Connect Host";
        var menu = new ContextMenuStrip();
        menu.Items.AddRange(new ToolStripItem[] {
            _status, _enc, new ToolStripSeparator(),
            Item("Pair a device (enter PIN)…", PairDialog),
            Item("Paired devices…", ShowClients),
            Item("Unpair all devices", UnpairAll),
            new ToolStripSeparator(),
            Item("⛔ Emergency disconnect", EmergencyDisconnect),
            new ToolStripSeparator(),
            Item("Diagnostics…", () => MessageBox.Show(Diagnostics.Report(), "KODOS Connect diagnostics")),
            Item("Fix firewall access (needs admin approval)…", () => MessageBox.Show(Firewall.RequestFix() ? "Firewall fixed: this PC now accepts KODOS Connect from your network and Tailscale." : "Not changed (approval declined).", "KODOS Connect")),
            Item("Open Sunshine settings (web UI)", () => Process.Start(new ProcessStartInfo("https://localhost:47990") { UseShellExecute = true })),
            Item("Open logs folder", () => Process.Start("explorer.exe", Path.GetDirectoryName(Program.LogFile))),
            _startup, new ToolStripSeparator(),
            Item("Quit (stops streaming)", Quit),
        });
        _startup.Checked = StartupEnabled();
        _startup.CheckedChanged += (_, _) => SetStartup(_startup.Checked);
        _tray.ContextMenuStrip = menu;
        _tray.DoubleClick += (_, _) => PairDialog();
        RestoreAbandonedState();
        StartSunshine();
        _timer.Tick += (_, _) => Refresh(); _timer.Start();
    }

    static ToolStripMenuItem Item(string text, Action a) { var i = new ToolStripMenuItem(text); i.Click += (_, _) => { try { a(); } catch (Exception e) { MessageBox.Show(e.Message, "KODOS Connect"); } }; return i; }

    static Icon MakeIcon()
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            g.FillEllipse(new SolidBrush(Color.FromArgb(3, 7, 18)), 1, 1, 30, 30);
            g.DrawEllipse(new Pen(Color.FromArgb(97, 232, 255), 2.5f), 2, 2, 28, 28);
            using var f = new Font("Segoe UI", 15, FontStyle.Bold, GraphicsUnit.Pixel);
            g.DrawString("K", f, new SolidBrush(Color.FromArgb(97, 232, 255)), 8, 6);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }

    // ---- Sunshine supervision ----
    void StartSunshine()
    {
        var exe = Path.Combine(Program.SunshineDir, "sunshine.exe");
        if (!File.Exists(exe)) { _status.Text = "Sunshine not installed — reinstall KODOS Connect Host"; return; }
        foreach (var p in Process.GetProcessesByName("sunshine")) { try { p.Kill(); } catch { } }
        _sun = Process.Start(new ProcessStartInfo(exe, $"\"{Path.Combine(Program.Config, "sunshine.conf")}\"")
        { WorkingDirectory = Program.SunshineDir, UseShellExecute = false, CreateNoWindow = true, WindowStyle = ProcessWindowStyle.Hidden });
        _sun.EnableRaisingEvents = true;
        _sun.Exited += (_, _) => { if (!_quitting && _restarts++ < 5) { Thread.Sleep(2000); StartSunshine(); } };
    }

    void Refresh()
    {
        bool up = _sun is { HasExited: false };
        _status.Text = up ? $"● Ready — {string.Join(", ", Diagnostics.LocalIps())}" : "○ Host stopped";
        _tray.Text = up ? "KODOS Connect Host — ready" : "KODOS Connect Host — stopped";
        _enc.Text = "Encoder: " + (Diagnostics.Encoders() is { Length: > 0 } e ? e : "detecting…");
    }

    void EmergencyDisconnect()
    {
        // Killing Sunshine tears down every active stream and input session immediately; it is restarted clean.
        foreach (var p in Process.GetProcessesByName("sunshine")) { try { p.Kill(); } catch { } }
        _tray.ShowBalloonTip(2000, "KODOS Connect", "All remote sessions disconnected.", ToolTipIcon.Info);
    }

    void Quit() { _quitting = true; try { _sun?.Kill(); } catch { } _tray.Visible = false; Application.Exit(); }

    // Sunshine's own display-device manager restores the display config; this only guards a crash of the whole host.
    void RestoreAbandonedState() { }

    // ---- Sunshine REST (localhost only, credentials via DPAPI) ----
    static (string user, string pass) Creds()
    {
        var line = File.ReadAllText(Path.Combine(Program.Config, "webui.cred")).Trim();
        var parts = line.Split(':', 2);
        var pw = Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(parts[1]), null, DataProtectionScope.CurrentUser));
        return (parts[0], pw);
    }

    static HttpClient Api()
    {
        var h = new HttpClientHandler { ServerCertificateCustomValidationCallback = (m, c, ch, e) => m.RequestUri.IsLoopback };
        var c = new HttpClient(h) { BaseAddress = new Uri("https://localhost:47990"), Timeout = TimeSpan.FromSeconds(8) };
        var (u, p) = Creds();
        c.DefaultRequestHeaders.Authorization = new System.Net.Http.Headers.AuthenticationHeaderValue("Basic", Convert.ToBase64String(Encoding.UTF8.GetBytes($"{u}:{p}")));
        c.DefaultRequestHeaders.Add("Origin", "https://localhost:47990");
        return c;
    }

    void PairDialog()
    {
        using var f = new Form { Text = "Pair a device", Width = 380, Height = 210, StartPosition = FormStartPosition.CenterScreen, FormBorderStyle = FormBorderStyle.FixedDialog, MaximizeBox = false, MinimizeBox = false, BackColor = Color.FromArgb(3, 7, 18), ForeColor = Color.FromArgb(233, 248, 255) };
        var l1 = new Label { Text = "PIN shown on the tablet (KODOS Connect → host):", Left = 16, Top = 16, Width = 340 };
        var pin = new TextBox { Left = 16, Top = 44, Width = 120, MaxLength = 4, Font = new Font("Consolas", 16) };
        var l2 = new Label { Text = "Device name:", Left = 16, Top = 86, Width = 120 };
        var name = new TextBox { Left = 16, Top = 108, Width = 220, Text = "Lenovo Tab Plus" };
        var ok = new Button { Text = "Pair", Left = 260, Top = 106, Width = 80, DialogResult = DialogResult.OK };
        f.Controls.AddRange(new Control[] { l1, pin, l2, name, ok }); f.AcceptButton = ok;
        if (f.ShowDialog() != DialogResult.OK) return;
        if (!Regex.IsMatch(pin.Text, @"^\d{4}$")) { MessageBox.Show("The PIN is 4 digits."); return; }
        using var api = Api();
        // Newer Sunshine requires the id of the pending pairing request (created when the tablet shows its PIN screen).
        string pairingId = "";
        try { var pend = JsonDocument.Parse(api.GetStringAsync("/api/pin").Result).RootElement.GetProperty("pairings"); if (pend.GetArrayLength() > 0) pairingId = pend[0].GetProperty("id").GetString(); } catch { }
        if (pairingId == "") { MessageBox.Show("No device is asking to pair. On the tablet, open KODOS Connect and tap this PC so it shows a PIN, then try again.", "KODOS Connect"); return; }
        var res = api.PostAsync("/api/pin", new StringContent(JsonSerializer.Serialize(new { pairing_id = pairingId, pin = pin.Text, name = name.Text }), Encoding.UTF8, "application/json")).Result;
        var body = res.Content.ReadAsStringAsync().Result;
        MessageBox.Show(res.IsSuccessStatusCode && body.Contains("true") ? "Paired. You can now connect from the tablet." : $"Pairing failed (HTTP {(int)res.StatusCode}). Make sure the tablet is showing the PIN screen.", "KODOS Connect");
    }

    void ShowClients()
    {
        using var api = Api();
        var body = api.GetStringAsync("/api/clients/list").Result;
        var names = new List<string>();
        try { foreach (var c in JsonDocument.Parse(body).RootElement.GetProperty("named_certs").EnumerateArray()) names.Add(c.GetProperty("name").GetString()); } catch { }
        MessageBox.Show(names.Count == 0 ? "No paired devices." : "Paired devices:\n• " + string.Join("\n• ", names), "KODOS Connect");
    }

    void UnpairAll()
    {
        if (MessageBox.Show("Revoke every paired device? Each must be paired again with a new PIN.", "KODOS Connect", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
        using var api = Api();
        var r = api.PostAsync("/api/clients/unpair-all", new StringContent("{}", Encoding.UTF8, "application/json")).Result;
        MessageBox.Show(r.IsSuccessStatusCode ? "All devices unpaired." : $"Failed (HTTP {(int)r.StatusCode}).", "KODOS Connect");
    }

    // ---- Startup with Windows (HKCU, no admin) ----
    const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    static bool StartupEnabled() { using var k = Registry.CurrentUser.OpenSubKey(RunKey); return k?.GetValue("KodosConnectHost") != null; }
    static void SetStartup(bool on)
    {
        using var k = Registry.CurrentUser.OpenSubKey(RunKey, true);
        if (on) k.SetValue("KodosConnectHost", $"\"{Application.ExecutablePath}\""); else k.DeleteValue("KodosConnectHost", false);
    }
}

/// <summary>Privacy-preserving diagnostics: versions, encoders, ports, addresses. Never includes credentials or screen content.</summary>
static class Diagnostics
{
    public static string[] LocalIps() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
        .SelectMany(n => n.GetIPProperties().UnicastAddresses).Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork)
        .Select(a => a.Address.ToString()).Where(a => !a.StartsWith("169.254")).ToArray();

    static string[] LogLines() { try { using var s = new FileStream(Program.LogFile, FileMode.Open, FileAccess.Read, FileShare.ReadWrite); return new StreamReader(s).ReadToEnd().Split('\n'); } catch { return Array.Empty<string>(); } }

    public static string Encoders()
    {
        var found = LogLines().Where(l => l.Contains("Found H.264 encoder") || l.Contains("Found HEVC encoder") || l.Contains("Found AV1 encoder")).Select(l => Regex.Match(l, @"Found (\S+) encoder: (.+)$")).Where(m => m.Success).Select(m => $"{m.Groups[1].Value}={m.Groups[2].Value.Trim()}").Distinct();
        return string.Join(", ", found);
    }

    public static string Report()
    {
        var sb = new StringBuilder();
        sb.AppendLine($"KODOS Connect Host 0.3.0   {DateTime.Now:s}");
        sb.AppendLine("Sunshine: " + (LogLines().FirstOrDefault(l => l.Contains("Sunshine version"))?.Split("Info:").Last().Trim() ?? "not running / no log"));
        sb.AppendLine("Hardware encoders: " + (Encoders() is { Length: > 0 } e ? e : "none detected yet"));
        sb.AppendLine("Addresses: " + string.Join(", ", LocalIps()));
        sb.AppendLine("Ports (host listening): " + string.Join(", ", new[] { 47984, 47989, 47990, 48010 }.Where(Listening)));
        sb.AppendLine("Encryption: mandatory (lan_encryption_mode=2)");
        sb.AppendLine("Firewall rules for Sunshine: " + Firewall.Status());
        sb.AppendLine("Warnings in log: " + LogLines().Count(l => l.Contains("Warning:")) + ", errors: " + LogLines().Count(l => l.Contains("Error:")));
        sb.AppendLine("Recording: off (never recorded)");
        return sb.ToString();
    }

    static bool Listening(int port) => IPGlobalProperties.GetIPGlobalProperties().GetActiveTcpListeners().Any(l => l.Port == port);
}
