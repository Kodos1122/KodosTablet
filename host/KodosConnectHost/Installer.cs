using System.Diagnostics;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using Microsoft.Win32;

namespace KodosConnect;

/// <summary>
/// Per-user installer built into the host executable (no admin, no third-party installer tooling).
/// Run "KodosConnectHost-v0.3.0-Setup.exe" to install; "--uninstall" removes everything. Upgrades keep config and pairing.
/// </summary>
static class Installer
{
    const string UninstallKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\KodosConnectHost";
    static readonly string Bin = Path.Combine(Program.Root, "bin");

    public static bool IsSetupInvocation(string[] args) =>
        args.Contains("--install") || Path.GetFileName(Environment.ProcessPath ?? "").Contains("Setup", StringComparison.OrdinalIgnoreCase);

    static void Say(string m) { try { File.AppendAllText(Path.Combine(Program.Root, "logs", "install.log"), $"{DateTime.Now:s} {m}\r\n"); } catch { } Console.WriteLine(m); }

    public static int Install(bool silent)
    {
        try
        {
            Directory.CreateDirectory(Path.Combine(Program.Root, "logs"));
            Say("Stopping running host…");
            foreach (var n in new[] { "KodosConnectHost", "sunshine" })
                foreach (var p in Process.GetProcessesByName(n)) { if (p.Id == Environment.ProcessId) continue; try { p.Kill(); p.WaitForExit(3000); } catch { } }

            using var zipStream = Assembly.GetExecutingAssembly().GetManifestResourceStream("sunshine.zip");
            if (zipStream == null) { Fail(silent, "This build has no Sunshine payload; use the official Setup build."); return 2; }

            Directory.CreateDirectory(Bin); Directory.CreateDirectory(Program.Config);
            var target = Path.Combine(Bin, "KodosConnectHost.exe");
            Say("Installing host application…");
            File.Copy(Environment.ProcessPath!, target, true);
            using (var n = Assembly.GetExecutingAssembly().GetManifestResourceStream("NOTICE.txt")) if (n != null) using (var f = File.Create(Path.Combine(Program.Root, "NOTICE.txt"))) n.CopyTo(f);

            Say("Installing Sunshine (pinned, GPL-3.0)…");
            var sunRoot = Path.Combine(Program.Root, "sunshine");
            if (Directory.Exists(sunRoot)) Directory.Delete(sunRoot, true);
            new ZipArchive(zipStream).ExtractToDirectory(sunRoot);
            var sunExe = Path.Combine(sunRoot, "Sunshine", "sunshine.exe");

            var conf = Path.Combine(Program.Config, "sunshine.conf");
            if (!File.Exists(conf))
            {
                Say("Writing secure default configuration…");
                var c = Program.Config.Replace('\\', '/'); var l = Path.Combine(Program.Root, "logs").Replace('\\', '/');
                File.WriteAllText(conf, string.Join("\n", new[] {
                    $"sunshine_name = {Environment.MachineName}-KODOS", "origin_web_ui_allowed = pc", "upnp = disabled",
                    "lan_encryption_mode = 2", "wan_encryption_mode = 2", "hevc_mode = 2", "av1_mode = 0",
                    "nvenc_preset = 1", "nvenc_twopass = disabled", "min_threads = 2", "fec_percentage = 10",
                    "dd_configuration_option = ensure_active", "dd_resolution_option = auto", "dd_refresh_rate_option = auto",
                    "dd_config_revert_delay = 3000", "dd_hdr_option = disabled",
                    $"file_state = {c}/sunshine_state.json", $"credentials_file = {c}/sunshine_state.json", $"file_apps = {c}/apps.json", $"log_path = {l}/sunshine.log" }) + "\n", Encoding.ASCII);
                File.WriteAllText(Path.Combine(Program.Config, "apps.json"), "{\"env\":{},\"apps\":[{\"name\":\"Desktop\",\"image-path\":\"desktop.png\"}]}", Encoding.ASCII);
            }
            var credFile = Path.Combine(Program.Config, "webui.cred");
            if (!File.Exists(credFile))
            {
                Say("Creating protected web-UI credentials (Windows DPAPI, this user only)…");
                var pw = Convert.ToHexString(RandomNumberGenerator.GetBytes(12)).ToLowerInvariant();
                var psi = new ProcessStartInfo(sunExe) { WorkingDirectory = Path.GetDirectoryName(sunExe)!, UseShellExecute = false, CreateNoWindow = true };
                foreach (var a in new[] { conf, "--creds", "kodos", pw }) psi.ArgumentList.Add(a);
                Process.Start(psi)!.WaitForExit(20000);
                var enc = Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(pw), null, DataProtectionScope.CurrentUser));
                File.WriteAllText(credFile, "kodos:" + enc, Encoding.ASCII);
            }

            Say("Creating Start menu shortcut…");
            try
            {
                var lnk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "KODOS Connect Host.lnk");
                dynamic sh = Activator.CreateInstance(Type.GetTypeFromProgID("WScript.Shell")!)!;
                var s = sh.CreateShortcut(lnk); s.TargetPath = target; s.WorkingDirectory = Bin; s.Description = "KODOS Connect Host"; s.Save();
            }
            catch (Exception e) { Say("Shortcut skipped: " + e.Message); }

            Say("Registering uninstaller…");
            using (var k = Registry.CurrentUser.CreateSubKey(UninstallKey))
            {
                k.SetValue("DisplayName", "KODOS Connect Host"); k.SetValue("DisplayVersion", "0.3.0"); k.SetValue("Publisher", "KODOS");
                k.SetValue("InstallLocation", Program.Root); k.SetValue("UninstallString", $"\"{target}\" --uninstall");
            }

            Say("Launching host…");
            Process.Start(new ProcessStartInfo(target) { UseShellExecute = true });
            if (!silent) MessageBox.Show("KODOS Connect Host is installed and running.\n\nLook for the cyan K in the system tray. Right-click it → Pair a device, then connect from the tablet.\n\nIf the tablet can't find this PC, allow Sunshine through Windows Firewall when Windows asks.", "KODOS Connect Host");
            return 0;
        }
        catch (Exception e) { Fail(silent, "Install failed: " + e.Message); return 1; }
    }

    public static int Uninstall(bool silent)
    {
        if (!silent && MessageBox.Show("Remove KODOS Connect Host, its settings and all pairings?", "KODOS Connect Host", MessageBoxButtons.YesNo) != DialogResult.Yes) return 0;
        foreach (var n in new[] { "KodosConnectHost", "sunshine" })
            foreach (var p in Process.GetProcessesByName(n)) { if (p.Id == Environment.ProcessId) continue; try { p.Kill(); p.WaitForExit(3000); } catch { } }
        using (var k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run", true)) k?.DeleteValue("KodosConnectHost", false);
        Registry.CurrentUser.DeleteSubKeyTree(UninstallKey, false);
        try { File.Delete(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "KODOS Connect Host.lnk")); } catch { }
        // Display settings are restored by Sunshine's display-device manager at the end of each stream; this app changes nothing else.
        // The running exe cannot delete itself: a detached shell removes the folder once this process exits.
        Process.Start(new ProcessStartInfo("cmd.exe", $"/c ping -n 3 127.0.0.1 >nul & rmdir /s /q \"{Program.Root}\"") { CreateNoWindow = true, UseShellExecute = false });
        if (!silent) MessageBox.Show("KODOS Connect Host was removed.", "KODOS Connect Host");
        return 0;
    }

    static void Fail(bool silent, string m) { Say(m); if (!silent) MessageBox.Show(m, "KODOS Connect Host"); }
}
