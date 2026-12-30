using System.Net.Http.Headers;

namespace Tomeki;

// Accessed on the UI dispatcher after acquiring a network slot, never for local images.
internal sealed class CoverCooldown
{
    readonly Dictionary<string,long> deadlines=new(StringComparer.OrdinalIgnoreCase);
    public bool Blocked(string host,long now) => deadlines.GetValueOrDefault(host)>now;

    public void Record(string host,RetryConditionHeaderValue? retry,long now,DateTimeOffset utc)
    {
        var delay=retry?.Delta ?? (retry?.Date-utc) ?? TimeSpan.FromMinutes(1);
        long until=now+Math.Max(1000L,(long)Math.Ceiling(delay.TotalMilliseconds));
        deadlines[host]=Math.Max(until,deadlines.GetValueOrDefault(host));
    }
}
