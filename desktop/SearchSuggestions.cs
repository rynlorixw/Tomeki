using System.Text;

namespace Tomeki;

/// <summary>Suggest titles only from the caller's visible, filtered shelf.</summary>
public static class SearchSuggestions
{
    public static IReadOnlyList<string> Suggest(string query, IEnumerable<string> titles, int limit=3)
    {
        if (limit<=0 || query.Length>96) return [];
        var key=Normalize(query);
        if (key.Length<3) return [];
        var threshold=key.Length<7 ? 1 : 2;
        var singleWord=!key.Contains(' ');
        var best=new Dictionary<string,int>(StringComparer.OrdinalIgnoreCase);
        foreach(var title in titles)
        {
            if (string.IsNullOrWhiteSpace(title)) continue;
            var candidate=Normalize(title);
            if (candidate.Contains(key,StringComparison.Ordinal)) continue;
            var score=Distance(key,candidate,threshold);
            if (singleWord && score>1 && candidate.Contains(' '))
                foreach(var word in candidate.Split(' ',StringSplitOptions.RemoveEmptyEntries))
                    score=Math.Min(score,Distance(key,word,threshold));
            if (score<=threshold) best.TryAdd(title,score);
        }
        return best.OrderBy(pair=>pair.Value).ThenBy(pair=>pair.Key.Length)
            .ThenBy(pair=>pair.Key,StringComparer.OrdinalIgnoreCase)
            .Take(limit).Select(pair=>pair.Key).ToArray();
    }

    static string Normalize(string text)
    {
        var result=new StringBuilder();
        foreach(var c in text)
        {
            if (char.IsLetterOrDigit(c)) result.Append(char.ToUpperInvariant(c));
            else if (result.Length>0 && result[^1]!=' ') result.Append(' ');
        }
        return result.ToString().TrimEnd();
    }

    // Bounded optimal string alignment, including a single adjacent swap.
    static int Distance(string query, string word, int threshold)
    {
        if (Math.Abs(query.Length-word.Length)>threshold) return threshold+1;
        var stride=word.Length+1;
        Span<int> rows=stackalloc int[3*stride];
        for(int j=0;j<stride;j++) rows[j]=j;
        for(int i=1;i<=query.Length;i++)
        {
            int current=i%3*stride, last=(i-1)%3*stride, before=(i+1)%3*stride;
            rows[current]=i;
            int min=i;
            for(int j=1;j<stride;j++)
            {
                var cost=Math.Min(Math.Min(rows[current+j-1],rows[last+j])+1,
                    rows[last+j-1]+(query[i-1]==word[j-1]?0:1));
                if(i>1 && j>1 && query[i-1]==word[j-2] && query[i-2]==word[j-1])
                    cost=Math.Min(cost,rows[before+j-2]+1);
                rows[current+j]=cost;
                min=Math.Min(min,cost);
            }
            if(min>threshold) return threshold+1;
        }
        return rows[query.Length%3*stride+word.Length];
    }
}
