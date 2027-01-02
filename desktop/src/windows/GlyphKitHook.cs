using System;
using System.IO;
using System.Net;

static class GlyphKitHook
{
    static void Main(string[] arguments)
    {
        try
        {
            if (arguments.Length == 1) Report(arguments[0]);
        }
        catch (Exception)
        {
        }
    }

    static void Report(string tool)
    {
        var message = new MemoryStream();
        Console.OpenStandardInput().CopyTo(message);
        if (tool == "antigravity")
        {
            Console.Out.Write("{}\n");
            Console.Out.Flush();
        }
        var home = Setting("GLYPHKIT_HOME", Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".glyphkit"));
        var token = Path.Combine(home, "token");
        if (!File.Exists(token)) return;
        var request = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:" + Setting("GLYPHKIT_PORT", "47600") + "/v1/integrations/" + Uri.EscapeDataString(tool));
        request.Method = "POST";
        request.Proxy = null;
        request.Timeout = 2000;
        request.ReadWriteTimeout = 2000;
        request.ServicePoint.Expect100Continue = false;
        request.Headers["Authorization"] = "Bearer " + File.ReadAllText(token).Trim();
        request.ContentLength = message.Length;
        using (var body = request.GetRequestStream())
        {
            message.Position = 0;
            message.CopyTo(body);
        }
        using (request.GetResponse())
        {
        }
    }

    static string Setting(string name, string usual)
    {
        var value = Environment.GetEnvironmentVariable(name);
        return string.IsNullOrEmpty(value) ? usual : value;
    }
}
