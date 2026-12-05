package pl.sca.fix.core.dotnet.nuget;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Minimal NuGet V3 client with feed isolation and a short failure block. */
public final class NuGetVersionRepositoryClient {
    private final HttpClient http;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, BlockedFeed> blocked = new ConcurrentHashMap<>();

    public NuGetVersionRepositoryClient() { this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(); }

    public NuGetVersionResult findVersions(String packageId, List<String> feeds, Duration timeout) {
        List<NuGetVersionResult.Version> versions = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (String feed : feeds == null || feeds.isEmpty() ? List.of("https://api.nuget.org/v3-flatcontainer") : feeds) {
            BlockedFeed block = blocked.get(feed);
            if (block != null && block.until().isAfter(java.time.Instant.now())) { warnings.add(block.message()); continue; }
            try {
                String base = feed.replaceAll("/+$", "");
                URI uri = URI.create(base + "/" + packageId.toLowerCase(java.util.Locale.ROOT) + "/index.json");
                HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri).timeout(timeout).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 404) continue;
                if (response.statusCode() == 401 || response.statusCode() == 403) throw new IllegalStateException("HTTP " + response.statusCode());
                if (response.statusCode() < 200 || response.statusCode() >= 300) throw new IllegalStateException("HTTP " + response.statusCode());
                JsonNode values = mapper.readTree(response.body()).path("versions");
                for (JsonNode value : values) {
                    String text = value.asText();
                    versions.add(new NuGetVersionResult.Version(text, feed, true, text.contains("-")));
                }
            } catch (Exception exception) {
                String message = "NuGet feed unavailable: " + feed + " (" + exception.getMessage() + ")";
                warnings.add(message);
                blocked.put(feed, new BlockedFeed(java.time.Instant.now().plus(Duration.ofMinutes(10)), message));
            }
        }
        Map<String, NuGetVersionResult.Version> unique = new LinkedHashMap<>();
        versions.forEach(value -> unique.putIfAbsent(value.value(), value));
        return new NuGetVersionResult(List.copyOf(unique.values()), warnings.stream().distinct().toList());
    }

    private record BlockedFeed(java.time.Instant until, String message) { }
}
