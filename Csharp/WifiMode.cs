using System;
using System.Text;

namespace UssdApp
{
    // =====================================================================
    // WifiMode - the WiFi / MiFi ALTERNATE choice.
    //
    // This is purely additive. Nothing in CallRouter, the modem dial path,
    // or the existing fallback logic changes: this class only supplies the
    // verdicts and the two small control frames used when a user OPT IN to
    // staying on a WiFi/MiFi network after the cellular services are down.
    //
    // The honest boundary (do not oversell this):
    //   - A WiFi USSD verdict comes from MifiApi.Probe. "huawei-goform"
    //     means the gateway exposes the USSD command; "himi-spa" means the
    //     firmware does not. "unreachable:*" / "unknown:*" mean we COULD
    //     NOT tell, which is never reported as "supported".
    //   - "dialer inactive" applies to carrier USSD codes on that gateway.
    //     App-number (700-XXXXXXX), relay and same-network LAN calls remain
    //     available: free stays free, whatever the gateway firmware does.
    //   - Friend requests ride the sealed SendChat funnel as control frames
    //     (FREQ| / FRES|), so a relay never stores them as chat mail.
    //   - The prompt is opt-in and once per session. It never fires on a
    //     fresh profile (no modem was ever configured) or when the modem
    //     is still up.
    //
    // C# 5 / .NET 4.0 BCL only. Source is ASCII (no raw emoji).
    // =====================================================================
    public static class WifiMode
    {
        public enum UssdSupport { Unknown, Yes, No }

        // Translate the result of MifiApi.Probe into a three-way verdict.
        // Unknown never means Yes. Failure to reach the gateway is a fact
        // about our connection, not a fact about its firmware.
        public static UssdSupport ClassifyProbe(string probe)
        {
            if (string.IsNullOrEmpty(probe)) return UssdSupport.Unknown;
            if (probe == "huawei-goform") return UssdSupport.Yes;
            if (probe == "himi-spa") return UssdSupport.No;
            return UssdSupport.Unknown; // unreachable:*, unknown:*, anything else
        }

        // The dialer line the user asked for. inactive is true ONLY when we
        // positively know the WiFi gateway has no USSD command (and there is
        // no modem to fall back to). Free calling paths are still named so
        // the verdict cannot be read as "nothing works on WiFi".
        public static string DialerState(bool modeOn, bool modemOpen, UssdSupport support, out bool inactive)
        {
            inactive = false;
            if (modemOpen)
                return "Dialer active on the cellular modem (USSD and calls).";
            if (!modeOn)
                return "Dialer: connect the modem for carrier USSD and GSM calls.";
            if (support == UssdSupport.Yes)
                return "Dialer active on WiFi: this gateway supports USSD, and app/LAN calls work.";
            if (support == UssdSupport.No)
            {
                inactive = true;
                return "WiFi does not support USSD - dialer inactive for carrier codes. " +
                       "App numbers and same-network calls still work.";
            }
            return "WiFi USSD support not verified - carrier codes unavailable; " +
                   "app numbers and same-network calls still work.";
        }

        // A fresh install has no COM port chosen and never auto-connects.
        // That is the L9 line: do not derive a modem from the existence of
        // a port, and do not prompt someone who never configured one.
        public static bool ModemEverConfigured(string comPort, bool useSerial, bool autoConnect)
        {
            return !string.IsNullOrEmpty(comPort) || useSerial || autoConnect;
        }

        // The one-shot prompt rule: cellular services down, a non-cellular
        // uplink up, the user has a configured modem (so "down" is real),
        // WiFi mode not already chosen, and "do not ask again" not ticked.
        public static bool ShouldPrompt(bool modeOn, bool promptOff, bool modemOpen,
                                        bool networkUp, bool modemEverConfigured)
        {
            return !modeOn && !promptOff && !modemOpen && networkUp && modemEverConfigured;
        }

        private const int MaxName = 40;
        private const int MaxNumber = 24;

        // Pipes delimit the frame; control characters would break the
        // sealed relay funnel or forge a second field. Cap everything.
        private static string Clean(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "";
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < s.Length && b.Length < max; i++)
            {
                char ch = s[i];
                if (ch == '|' || ch < ' ' || ch == '\u007f') continue;
                b.Append(ch);
            }
            return b.ToString();
        }

        private static string Field(string text, int index, int max)
        {
            if (!IsRequest(text) && !IsResponse(text)) return "";
            string[] parts = text.Split('|');
            if (parts.Length <= index) return "";
            return Clean(parts[index], max);
        }

        // FREQ|display name|number -- the recipient learns who is asking
        // and gets a number to add if they accept.
        public static string BuildRequest(string name, string number)
        {
            return "FREQ|" + Clean(name, MaxName) + "|" + Clean(number, MaxNumber);
        }

        public static bool IsRequest(string text)
        {
            return text != null && text.StartsWith("FREQ|", StringComparison.Ordinal);
        }

        public static string RequestName(string text) { return Field(text, 1, MaxName); }
        public static string RequestNumber(string text) { return Field(text, 2, MaxNumber); }

        // FRES|1|name|number (accepted) / FRES|0|name|number (rejected).
        // The name and number are self-describing so the sender adds the
        // right contact without a directory lookup - and so the frame is
        // not positional-only (a missing field cannot shift a port).
        public static string BuildResponse(string name, string number, bool accepted)
        {
            return "FRES|" + (accepted ? "1" : "0") + "|" +
                   Clean(name, MaxName) + "|" + Clean(number, MaxNumber);
        }

        public static bool IsResponse(string text)
        {
            return text != null && text.StartsWith("FRES|", StringComparison.Ordinal);
        }

        public static bool ResponseAccepted(string text) { return Field(text, 1, 1) == "1"; }
        public static string ResponseName(string text) { return Field(text, 2, MaxName); }
        public static string ResponseNumber(string text) { return Field(text, 3, MaxNumber); }
    }
}
