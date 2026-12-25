package krispasi.omGames.hallsofcarnage;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/**
 * Keeps the game files in the server folder up to date with the ones in the plugin.
 *
 * <p>The list of installed files remembers what each file looked like when the plugin wrote it. An admin can change a
 * file and keep the change until an update brings a new version of that same file. Then the new one is used, and the old
 * one is kept in a separate folder. Files that never came with the plugin, such as own rooms, are left alone.
 */
final class HallsResourceManager {
    private static final String PREFIX = "hallsOfCarnage/";
    private static final String CONFIG = "halls-of-carnage.yml";
    private static final String INSTALLED = "installed-files.txt";
    private static final String REPLACED = "replaced-files";
    private static final Set<String> EXCLUDED = Set.of("level-maker.jar", "run.bat", "run.vbs");
    // Files of older versions that would still count, or that nothing reads any more.
    private static final Pattern RETIRED =
            Pattern.compile("modifiers/(untold_depths|dammed_corridors|endless_mixed|endless_base_game)/[^/]+"
                    + "|breakable_loot_pools/[^/]+|scenarios/shared\\.yml"
                    // These have their own folder for each level type now.
                    + "|breakables/(barrel|bookcase|chair|chest|crate|crate_pile|generator|kegs|lamp|metal_barrel|pots"
                    + "|radiator|scrap_heap|stool|table)\\.yml");

    private HallsResourceManager() {
    }

    /** What an update did. The replaced files are the ones that somebody had changed, or that may have been changed. */
    record Update(int updated, List<String> replaced, Path replacedFolder) {
    }

    static Update update(File folder) throws IOException {
        return install(folder, false);
    }

    /** Brings back the plugin's version of every game file, also of those that did not change in an update. */
    static Update reset(File folder) throws IOException {
        return install(folder, true);
    }

    private static Update install(File folder, boolean all) throws IOException {
        // Read every source before changing anything, including in exploded development builds.
        Map<String, byte[]> bundle = readBundle();
        Path root = folder.toPath().toAbsolutePath().normalize();
        for (String name : bundle.keySet()) {
            safeTarget(root, name);
        }
        Map<String, String> installed = readInstalled(root);
        Path replacedFolder = root.resolve(REPLACED).resolve(
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")));
        List<String> replaced = new ArrayList<>();
        int updated = 0;
        Map<String, String> next = new TreeMap<>();
        for (var resource : bundle.entrySet()) {
            String name = resource.getKey();
            Path target = safeTarget(root, name);
            boolean exists = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (name.equals(CONFIG)) {
                // The lobby and session settings belong to the server.
                if (!exists) {
                    write(target, resource.getValue());
                }
                continue;
            }
            String bundledHash = hash(resource.getValue());
            next.put(name, bundledHash);
            String currentHash = exists ? hash(Files.readAllBytes(target)) : "";
            if (currentHash.equals(bundledHash) || !all && exists && bundledHash.equals(installed.get(name))) {
                continue;
            }
            if (exists) {
                if (!currentHash.equals(installed.get(name))) {
                    keepOld(target, replacedFolder.resolve(name));
                    replaced.add(name);
                }
                updated++;
            }
            write(target, resource.getValue());
        }
        for (String name : filesNoLongerBundled(root, bundle.keySet(), installed)) {
            Path target = safeTarget(root, name);
            if (!hash(Files.readAllBytes(target)).equals(installed.get(name))) {
                keepOld(target, replacedFolder.resolve(name));
                replaced.add(name);
            }
            Files.deleteIfExists(target);
            updated++;
        }
        StringBuilder lines = new StringBuilder("# Written by the plugin, to know which files somebody has changed.\n");
        next.forEach((name, hash) -> lines.append(hash).append(' ').append(name).append('\n'));
        write(root.resolve(INSTALLED), lines.toString().getBytes(StandardCharsets.UTF_8));
        return new Update(updated, List.copyOf(replaced), replacedFolder);
    }

    private static List<String> filesNoLongerBundled(Path root, Set<String> bundled, Map<String, String> installed) throws IOException {
        List<String> names = new ArrayList<>();
        for (String name : installed.keySet()) {
            if (!bundled.contains(name) && Files.isRegularFile(safeTarget(root, name), LinkOption.NOFOLLOW_LINKS)) {
                names.add(name);
            }
        }
        for (String folder : List.of("modifiers", "breakable_loot_pools", "scenarios", "breakables")) {
            if (!Files.isDirectory(root.resolve(folder))) {
                continue;
            }
            try (var paths = Files.walk(root.resolve(folder))) {
                paths.filter(Files::isRegularFile)
                        .map(path -> root.relativize(path).toString().replace(File.separatorChar, '/'))
                        .filter(name -> RETIRED.matcher(name).matches() && !names.contains(name))
                        .forEach(names::add);
            }
        }
        return names;
    }

    private static Map<String, String> readInstalled(Path root) throws IOException {
        Map<String, String> installed = new HashMap<>();
        Path file = root.resolve(INSTALLED);
        if (Files.isRegularFile(file)) {
            for (String line : Files.readAllLines(file)) {
                int space = line.indexOf(' ');
                if (space > 0 && !line.startsWith("#")) {
                    installed.put(line.substring(space + 1), line.substring(0, space));
                }
            }
        }
        return installed;
    }

    private static void keepOld(Path file, Path copy) throws IOException {
        Files.createDirectories(copy.getParent());
        Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void write(Path target, byte[] content) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temporary, content);
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String hash(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, byte[]> readBundle() throws IOException {
        Map<String, byte[]> bundle = new LinkedHashMap<>();
        Path source;
        try {
            var codeSource = HallsResourceManager.class.getProtectionDomain().getCodeSource();
            if (codeSource == null) {
                throw new IOException("Halls plugin code source is unavailable.");
            }
            source = Path.of(codeSource.getLocation().toURI());
        } catch (URISyntaxException | RuntimeException ex) {
            throw new IOException("Cannot resolve Halls plugin code source.", ex);
        }
        if (Files.isDirectory(source)) {
            Path resources = source.resolve("hallsOfCarnage");
            if (!Files.isDirectory(resources, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Bundled Halls resource directory is missing: " + resources);
            }
            try (var paths = Files.walk(resources)) {
                for (Path path : paths.sorted().toList()) {
                    if (Files.isSymbolicLink(path)) {
                        throw new IOException("Symbolic link in bundled Halls resources: " + path);
                    }
                    if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        String name = resources.relativize(path).toString().replace(File.separatorChar, '/');
                        validateName(name);
                        if (!excluded(name)) {
                            bundle.put(name, Files.readAllBytes(path));
                        }
                    }
                }
            }
            Path config = source.resolve(CONFIG);
            if (Files.isSymbolicLink(config)) {
                throw new IOException("Symbolic link in bundled Halls config: " + config);
            }
            bundle.put(CONFIG, Files.readAllBytes(config));
        } else {
            try (JarFile jar = new JarFile(source.toFile())) {
                var entries = jar.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (entry.isDirectory() || !entry.getName().startsWith(PREFIX)) {
                        continue;
                    }
                    String name = entry.getName().substring(PREFIX.length());
                    validateName(name);
                    if (!excluded(name)) {
                        try (InputStream input = jar.getInputStream(entry)) {
                            if (bundle.putIfAbsent(name, input.readAllBytes()) != null) {
                                throw new IOException("Duplicate bundled Halls resource: " + name);
                            }
                        }
                    }
                }
                var config = jar.getJarEntry(CONFIG);
                if (config == null) {
                    throw new IOException("Bundled Halls config is missing.");
                }
                try (InputStream input = jar.getInputStream(config)) {
                    bundle.put(CONFIG, input.readAllBytes());
                }
            }
        }
        if (bundle.size() <= 1) {
            throw new IOException("No bundled Halls game resources found.");
        }
        return bundle;
    }

    private static boolean excluded(String name) {
        // A build without "clean" can still have files that are gone from the sources.
        return EXCLUDED.contains(name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT))
                || RETIRED.matcher(name).matches();
    }

    private static void validateName(String name) throws IOException {
        if (name.isEmpty() || name.contains("\\") || name.contains(":")) {
            throw new IOException("Unsafe bundled Halls resource path: " + name);
        }
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                throw new IOException("Unsafe bundled Halls resource path: " + name);
            }
        }
    }

    private static Path safeTarget(Path root, String name) throws IOException {
        validateName(name);
        Path target = root.resolve(name).normalize();
        if (!target.startsWith(root) || target.equals(root)) {
            throw new IOException("Halls resource path escapes the data folder: " + name);
        }
        for (Path path = target; path != null; path = path.getParent()) {
            if (Files.isSymbolicLink(path)) {
                throw new IOException("Symbolic link in Halls resource destination: " + path);
            }
        }
        return target;
    }
}
