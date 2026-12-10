// Minimal stand-ins for the two WPF-side symbols CallServer/Security need.
// VoipCrypto is generated verbatim from VoipService.cs by sync_crypto.ps1,
// because Security.cs uses its DH handshake as well as its AES-CTR/MAC helpers.
using System;
using System.IO;
using System.Net;
using System.Net.Sockets;

namespace UssdApp
{
    public static class Hang
    {
        // Opt-in breadcrumbs; off by default so a relay does not fill a disk
        // just by answering keepalives. Set USSD_RELAY_TRACE=1 to enable.
        public static void Trace(string s)
        {
            if (Environment.GetEnvironmentVariable("USSD_RELAY_TRACE") != "1") return;
            try
            {
                string path = Path.Combine(Home.Dir, "hang_trace.txt");
                using (FileStream fs = new FileStream(path, FileMode.Append, FileAccess.Write, FileShare.ReadWrite))
                using (StreamWriter sw = new StreamWriter(fs))
                {
                    sw.WriteLine(DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ") + " [t" +
                        System.Threading.Thread.CurrentThread.ManagedThreadId + "] " + s);
                }
            }
            catch { }
        }
    }

    public static class VoipService
    {
        // Same local-address probe as VoipService.cs:2591. No packet is sent;
        // the UDP socket is only asked what source address a route would use.
        public static IPAddress GetLocalIp()
        {
            try
            {
                using (Socket s = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp))
                {
                    s.Connect("8.8.8.8", 80);
                    return ((IPEndPoint)s.LocalEndPoint).Address;
                }
            }
            catch { return IPAddress.Loopback; }
        }
    }
}
