using System.Diagnostics;
using System.Security.Principal;

namespace KodosConnect;

/// <summary>
/// Repairs Windows Firewall access for Sunshine. When Windows' first-run prompt is dismissed it creates explicit
/// BLOCK rules (which override any allow). This removes those and adds program-scoped ALLOW rules limited to the local
/// subnet and the Tailscale range (100.64.0.0/10). The web admin port (47990) is never opened: it stays localhost-only.
/// Needs one UAC approval; the user is never asked to type commands.
/// </summary>
static class Firewall
{
    const string RuleName = "KODOS Connect (Sunshine)";
    public static readonly string Exe = Path.Combine(Program.SunshineDir, "sunshine.exe");

    static bool IsAdmin() => new WindowsPrincipal(WindowsIdentity.GetCurrent()).IsInRole(WindowsBuiltInRole.Administrator);

    /// <summary>Requests elevation (UAC) and runs the repair. Returns false if the user declined.</summary>
    public static bool RequestFix()
    {
        if (IsAdmin()) return Apply() == 0;
        try
        {
            var p = Process.Start(new ProcessStartInfo(Environment.ProcessPath!, "--fix-firewall-elevated") { UseShellExecute = true, Verb = "runas" });
            p!.WaitForExit(); return p.ExitCode == 0;
        }
        catch { return false; } // UAC declined / unavailable
    }

    static int Netsh(string args)
    {
        var p = Process.Start(new ProcessStartInfo("netsh", "advfirewall firewall " + args) { UseShellExecute = false, CreateNoWindow = true })!;
        p.WaitForExit(); return p.ExitCode;
    }

    public static int Apply()
    {
        // 1) remove explicit block rules (and our own earlier allow rules) for exactly this program
        Netsh($"delete rule name=all program=\"{Exe}\"");
        Netsh($"delete rule name=\"{RuleName}\"");
        // 2) program-scoped allow rules, private + public profiles (Wi-Fi is often "Public"), remote limited to LAN + Tailscale
        int rc = 0;
        foreach (var proto in new[] { "TCP", "UDP" })
            rc |= Netsh($"add rule name=\"{RuleName}\" dir=in action=allow program=\"{Exe}\" enable=yes profile=private,public protocol={proto} remoteip=LocalSubnet,100.64.0.0/10");
        return rc;
    }

    /// <summary>Human-readable state for diagnostics: are there blocks, and is our allow present?</summary>
    public static string Status()
    {
        var psi = new ProcessStartInfo("powershell.exe", "-NoProfile -Command \"$r=Get-NetFirewallRule -ErrorAction SilentlyContinue | ? { ($_ | Get-NetFirewallApplicationFilter).Program -like '*kodosconnect*sunshine*' }; 'allow='+(($r|?{$_.Action -eq 'Allow' -and $_.Enabled -eq 'True'}|measure).Count)+' block='+(($r|?{$_.Action -eq 'Block' -and $_.Enabled -eq 'True'}|measure).Count)\"")
        { UseShellExecute = false, RedirectStandardOutput = true, CreateNoWindow = true };
        try { using var p = Process.Start(psi)!; var o = p.StandardOutput.ReadToEnd().Trim(); p.WaitForExit(15000); return o; } catch { return "unknown"; }
    }
}
