package ru.pechenkanow.emeraldbuddy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Скачивание моделей и программ (один раз), с прогрессом. */
public final class Downloader {
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.ALWAYS)
			.connectTimeout(Duration.ofSeconds(15))
			.build();

	private Downloader() {}

	/** Скачивает файл (сначала во временный, потом переименовывает — чтобы не было «битых» файлов). */
	public static void download(String url, Path target, String label, Consumer<String> progress) throws Exception {
		Files.createDirectories(target.getParent());
		Path part = target.resolveSibling(target.getFileName() + ".part");
		HttpRequest req = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "EmeraldBuddy").build();
		HttpResponse<InputStream> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofInputStream());
		if (resp.statusCode() / 100 != 2) throw new RuntimeException("HTTP " + resp.statusCode() + " для " + url);
		long total = resp.headers().firstValueAsLong("Content-Length").orElse(-1);
		try (InputStream in = resp.body(); var out = Files.newOutputStream(part)) {
			byte[] buf = new byte[1 << 16];
			long done = 0, lastReport = 0;
			int n;
			while ((n = in.read(buf)) > 0) {
				out.write(buf, 0, n);
				done += n;
				if (done - lastReport > (1 << 20)) {
					lastReport = done;
					progress.accept(label + ": " + (total > 0 ? (done * 100 / total) + "%" : (done >> 20) + " МБ"));
				}
			}
		} catch (Exception e) {
			Files.deleteIfExists(part);
			if (e.getMessage() != null && e.getMessage().toLowerCase().contains("space")) {
				throw new RuntimeException("не хватает места на диске. Укажи другую папку: /gem data <путь>");
			}
			throw e;
		}
		Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
	}

	public static void unzip(Path zip, Path dir) throws Exception {
		Files.createDirectories(dir);
		try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
			ZipEntry e;
			while ((e = zin.getNextEntry()) != null) {
				Path target = dir.resolve(e.getName()).normalize();
				if (!target.startsWith(dir)) continue; // защита от zip-slip
				if (e.isDirectory()) {
					Files.createDirectories(target);
				} else {
					Files.createDirectories(target.getParent());
					Files.copy(zin, target, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}
	}

	/** Найти файл по имени внутри папки (на любой глубине). */
	public static Path find(Path dir, String fileName) throws Exception {
		if (!Files.isDirectory(dir)) return null;
		try (Stream<Path> s = Files.walk(dir, 6)) {
			return s.filter(p -> p.getFileName().toString().equalsIgnoreCase(fileName)).findFirst().orElse(null);
		}
	}

	/** Ссылка на файл из последнего релиза GitHub. */
	public static String githubAsset(String repo, String assetName) throws Exception {
		HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + repo + "/releases/latest"))
				.header("User-Agent", "EmeraldBuddy").header("Accept", "application/vnd.github+json").build();
		HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() / 100 != 2) throw new RuntimeException("GitHub HTTP " + resp.statusCode());
		JsonObject json = JsonParser.parseString(resp.body()).getAsJsonObject();
		for (JsonElement a : json.getAsJsonArray("assets")) {
			JsonObject o = a.getAsJsonObject();
			if (o.get("name").getAsString().equalsIgnoreCase(assetName)) return o.get("browser_download_url").getAsString();
		}
		throw new RuntimeException("в релизе нет файла " + assetName);
	}

	public static boolean isWindows() {
		return System.getProperty("os.name").toLowerCase().contains("win");
	}
}
