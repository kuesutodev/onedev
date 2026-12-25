package io.onedev.server.data;

import static io.onedev.server.persistence.PersistenceUtils.callWithTransaction;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.bootstrap.Bootstrap;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.commons.utils.FileUtils;
import io.onedev.commons.utils.ZipUtils;
import io.onedev.commons.utils.command.LineConsumer;
import io.onedev.server.OneDev;
import io.onedev.server.git.GitUtils;

@Singleton
public class InstanceArchiveManager {

	private static final Logger logger = LoggerFactory.getLogger(InstanceArchiveManager.class);

	private static final String MANIFEST = "manifest.json";

	private static final String DB_DIR = "db";

	private static final String SITE_DIR = "site";

	private static final String PROJECTS_DIR = "projects";

	private static final String ASSETS_DIR = "assets";

	private static final String LIB_DIR = "lib";

	static final int DEFAULT_MAX_ARCHIVE_ENTRIES = 250_000;

	static final long DEFAULT_MAX_UNCOMPRESSED_BYTES = 20L * 1024 * 1024 * 1024;

	private static final int MAX_MANIFEST_BYTES = 1024 * 1024;

	private static final int STREAM_BUFFER_BYTES = 65_536;

	private static final Set<PosixFilePermission> OWNER_DIR_PERMS =
			PosixFilePermissions.fromString("rwx------");

	private static final Set<PosixFilePermission> OWNER_FILE_PERMS =
			PosixFilePermissions.fromString("rw-------");

	private final DataService dataService;

	private final ObjectMapper objectMapper;

	private final int maxArchiveEntries;

	private final long maxUncompressedBytes;

	@Inject
	public InstanceArchiveManager(DataService dataService, ObjectMapper objectMapper) {
		this(dataService, objectMapper, DEFAULT_MAX_ARCHIVE_ENTRIES, DEFAULT_MAX_UNCOMPRESSED_BYTES);
	}

	InstanceArchiveManager(DataService dataService, ObjectMapper objectMapper,
			int maxArchiveEntries, long maxUncompressedBytes) {
		this.dataService = dataService;
		this.objectMapper = objectMapper;
		this.maxArchiveEntries = maxArchiveEntries;
		this.maxUncompressedBytes = maxUncompressedBytes;
	}

	public void exportArchive(File archiveFile) {
		exportArchive(archiveFile, RepositoryArchiveMode.FULL);
	}

	public void exportArchive(File archiveFile, RepositoryArchiveMode repositoryMode) {
		var tempDir = createPrivateTempDir("instance-archive");
		var zipStageDir = createPrivateTempDir("instance-archive-zip");
		try {
			var dbDir = new File(tempDir, DB_DIR);
			var siteDir = new File(tempDir, SITE_DIR);
			var projectsDir = new File(siteDir, PROJECTS_DIR);
			var assetsDir = new File(siteDir, ASSETS_DIR);
			var libDir = new File(siteDir, LIB_DIR);

			FileUtils.createDir(dbDir);
			dataService.exportData(dbDir);
			copyProjects(new File(Bootstrap.getSiteDir(), PROJECTS_DIR), projectsDir, repositoryMode);
			copyIfExists(OneDev.getAssetsDir(), assetsDir);
			copyIfExists(new File(Bootstrap.installDir, "site/" + LIB_DIR), libDir);

			writeManifest(tempDir, dbDir, projectsDir, assetsDir, libDir, repositoryMode);
			// Ant Zip treats an existing 0-byte file as an archive to update and fails;
			// build inside an owner-only staging directory first, chmod 0600, then move into place.
			var stagedZip = new File(zipStageDir, "instance-archive.zip");
			ZipUtils.zip(tempDir, stagedZip, null);
			enforcePrivatePermissions(stagedZip.toPath(), false);
			File parent = archiveFile.getAbsoluteFile().getParentFile();
			if (parent != null && !parent.exists())
				FileUtils.createDir(parent);
			Files.move(stagedZip.toPath(), archiveFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
			enforcePrivatePermissions(archiveFile.toPath(), false);
		} catch (IOException e) {
			throw new RuntimeException(e);
		} finally {
			FileUtils.deletePath(zipStageDir);
			FileUtils.deletePath(tempDir);
		}
	}

	public InstanceArchiveManifest restoreArchive(File archiveFile) {
		var tempDir = createPrivateTempDir("restore-archive");
		try {
			preflightArchive(archiveFile, tempDir);
			extractArchiveSafely(archiveFile, tempDir);
			var manifest = readManifest(tempDir);
			validateVersion(manifest);
			validateChecksums(tempDir, manifest);
			restoreDatabase(new File(tempDir, DB_DIR));
			restoreSite(new File(tempDir, SITE_DIR));
			return manifest;
		} finally {
			FileUtils.deletePath(tempDir);
		}
	}

	public InstanceArchiveManifest verifyArchive(File archiveFile) {
		var tempDir = createPrivateTempDir("verify-archive");
		try {
			preflightArchive(archiveFile, tempDir);
			extractArchiveSafely(archiveFile, tempDir);
			var manifest = readManifest(tempDir);
			validateVersion(manifest);
			validateChecksums(tempDir, manifest);
			return manifest;
		} finally {
			FileUtils.deletePath(tempDir);
		}
	}

	public File createPrivateTempDir(String prefix) {
		try {
			Path baseDir = resolvePrivateTempRoot();
			Path dir;
			if (supportsPosix(baseDir)) {
				dir = Files.createTempDirectory(baseDir, prefix + "-",
						PosixFilePermissions.asFileAttribute(OWNER_DIR_PERMS));
			} else {
				dir = Files.createTempDirectory(baseDir, prefix + "-");
			}
			enforcePrivatePermissions(dir, true);
			return dir.toFile();
		} catch (IOException e) {
			throw new RuntimeException("Failed to create private staging directory", e);
		}
	}

	public File createPrivateTempFile(String prefix, String suffix) {
		try {
			Path baseDir = resolvePrivateTempRoot();
			Path file;
			if (supportsPosix(baseDir)) {
				file = Files.createTempFile(baseDir, prefix + "-", suffix,
						PosixFilePermissions.asFileAttribute(OWNER_FILE_PERMS));
			} else {
				file = Files.createTempFile(baseDir, prefix + "-", suffix);
			}
			enforcePrivatePermissions(file, false);
			return file.toFile();
		} catch (IOException e) {
			throw new RuntimeException("Failed to create private staging file", e);
		}
	}

	private Path resolvePrivateTempRoot() throws IOException {
		if (Bootstrap.installDir != null && Bootstrap.installDir.isDirectory()) {
			Path installTemp = Bootstrap.installDir.toPath().resolve("temp");
			if (!Files.exists(installTemp, LinkOption.NOFOLLOW_LINKS)) {
				if (supportsPosix(Bootstrap.installDir.toPath())) {
					Files.createDirectories(installTemp,
							PosixFilePermissions.asFileAttribute(OWNER_DIR_PERMS));
				} else {
					Files.createDirectories(installTemp);
				}
			}
			enforcePrivatePermissions(installTemp, true);
			return installTemp;
		}
		return Path.of(System.getProperty("java.io.tmpdir"));
	}

	static void enforcePrivatePermissions(Path path, boolean directory) throws IOException {
		if (supportsPosix(path)) {
			Files.setPosixFilePermissions(path, directory ? OWNER_DIR_PERMS : OWNER_FILE_PERMS);
		} else {
			File file = path.toFile();
			file.setReadable(false, false);
			file.setWritable(false, false);
			file.setExecutable(false, false);
			file.setReadable(true, true);
			file.setWritable(true, true);
			if (directory)
				file.setExecutable(true, true);
		}
	}

	private static boolean supportsPosix(Path path) {
		return Files.getFileAttributeView(path, PosixFileAttributeView.class) != null;
	}

	void preflightArchive(File archiveFile, File stagingDir) {
		if (archiveFile == null || !archiveFile.isFile())
			throw new ExplicitException("Archive file not found: " + archiveFile);

		try {
			Path canonicalRoot = stagingDir.toPath().toRealPath();
			int entryCount = 0;
			long declaredBytes = 0;

			try (var zipFile = new ZipFile(archiveFile, StandardCharsets.UTF_8)) {
				ZipEntry manifestEntry = zipFile.getEntry(MANIFEST);
				if (manifestEntry != null) {
					if (manifestEntry.isDirectory())
						throw new ExplicitException("Archive manifest must be a regular file");
					byte[] manifestBytes = readBoundedEntryBytes(zipFile, manifestEntry);
					var manifest = objectMapper.readValue(manifestBytes, InstanceArchiveManifest.class);
					validateManifestMetadata(manifest);
					validateVersion(manifest);
				}

				var entries = zipFile.entries();
				while (entries.hasMoreElements()) {
					ZipEntry entry = entries.nextElement();
					entryCount++;
					if (entryCount > maxArchiveEntries) {
						throw new ExplicitException(
								"Archive exceeds maximum entry count limit (" + maxArchiveEntries + ")");
					}
					String entryName = entry.getName();
					boolean isDir = entry.isDirectory() || entryName.endsWith("/");
					validateArchiveEntryPath(entryName, isDir, canonicalRoot);
					if (entry.getSize() > 0) {
						declaredBytes += entry.getSize();
						if (declaredBytes > maxUncompressedBytes) {
							throw new ExplicitException(
									"Archive exceeds maximum uncompressed size limit (" + maxUncompressedBytes + " bytes)");
						}
					}
				}
			}

			long requiredBytes = Math.max(declaredBytes, archiveFile.length());
			long usableBytes = Files.getFileStore(canonicalRoot).getUsableSpace();
			if (usableBytes > 0 && requiredBytes > usableBytes) {
				throw new ExplicitException("Insufficient disk space in archive staging directory ("
						+ usableBytes + " bytes available, at least " + requiredBytes + " bytes required)");
			}
		} catch (ExplicitException e) {
			throw e;
		} catch (IOException e) {
			throw new ExplicitException("Failed to inspect archive: " + e.getMessage(), e);
		}
	}

	private byte[] readBoundedEntryBytes(ZipFile zipFile, ZipEntry entry) throws IOException {
		long maxManifestAllowed = Math.min(MAX_MANIFEST_BYTES, maxUncompressedBytes);
		try (var input = zipFile.getInputStream(entry);
				var output = new ByteArrayOutputStream()) {
			byte[] buffer = new byte[8192];
			long total = 0;
			int read;
			while ((read = input.read(buffer)) != -1) {
				total += read;
				if (total > maxUncompressedBytes) {
					throw new ExplicitException(
							"Archive exceeds maximum uncompressed size limit (" + maxUncompressedBytes + " bytes)");
				}
				if (total > maxManifestAllowed) {
					throw new ExplicitException(
							"Archive manifest exceeds maximum permitted size (" + MAX_MANIFEST_BYTES + " bytes)");
				}
				output.write(buffer, 0, read);
			}
			return output.toByteArray();
		}
	}

	private Path validateArchiveEntryPath(String entryName, boolean isDirectory, Path canonicalRoot) {
		if (entryName.isEmpty() || entryName.indexOf('\0') >= 0
				|| entryName.contains("\\") || entryName.startsWith("/")
				|| entryName.contains(":")) {
			throw new ExplicitException("Invalid or unsafe archive entry path: " + entryName);
		}

		Path resolved = canonicalRoot.resolve(entryName).normalize();
		if (resolved.equals(canonicalRoot) || !resolved.startsWith(canonicalRoot)) {
			throw new ExplicitException("Archive entry escapes extraction root: " + entryName);
		}

		String normalized = canonicalRoot.relativize(resolved).toString().replace('\\', '/');
		boolean allowed = (!isDirectory && MANIFEST.equals(normalized))
				|| DB_DIR.equals(normalized)
				|| normalized.startsWith(DB_DIR + "/")
				|| (isDirectory && SITE_DIR.equals(normalized))
				|| (SITE_DIR + "/" + PROJECTS_DIR).equals(normalized)
				|| normalized.startsWith(SITE_DIR + "/" + PROJECTS_DIR + "/")
				|| (SITE_DIR + "/" + ASSETS_DIR).equals(normalized)
				|| normalized.startsWith(SITE_DIR + "/" + ASSETS_DIR + "/")
				|| (SITE_DIR + "/" + LIB_DIR).equals(normalized)
				|| normalized.startsWith(SITE_DIR + "/" + LIB_DIR + "/");
		if (!allowed) {
			throw new ExplicitException("Unexpected archive entry outside permitted segments: " + entryName);
		}
		return resolved;
	}

	void extractArchiveSafely(File archiveFile, File targetDir) {
		if (archiveFile == null || !archiveFile.isFile())
			throw new ExplicitException("Archive file not found: " + archiveFile);

		try {
			Path canonicalRoot = targetDir.toPath().toRealPath();
			long totalBytes = 0;
			int entryCount = 0;
			byte[] buffer = new byte[STREAM_BUFFER_BYTES];

			try (var zis = new ZipInputStream(
					new BufferedInputStream(new FileInputStream(archiveFile), STREAM_BUFFER_BYTES),
					StandardCharsets.UTF_8)) {
				ZipEntry entry;
				while ((entry = zis.getNextEntry()) != null) {
					entryCount++;
					if (entryCount > maxArchiveEntries) {
						throw new ExplicitException(
								"Archive exceeds maximum entry count limit (" + maxArchiveEntries + ")");
					}

					String entryName = entry.getName();
					boolean isDir = entry.isDirectory() || entryName.endsWith("/");
					Path resolved = validateArchiveEntryPath(entryName, isDir, canonicalRoot);

					if (isDir) {
						ensureDirectoryNoSymlinks(canonicalRoot, resolved);
						continue;
					}

					ensureDirectoryNoSymlinks(canonicalRoot, resolved.getParent());
					if (Files.exists(resolved, LinkOption.NOFOLLOW_LINKS)) {
						throw new ExplicitException("Duplicate or conflicting archive entry: " + entryName);
					}

					try (var out = new BufferedOutputStream(new FileOutputStream(resolved.toFile()), STREAM_BUFFER_BYTES)) {
						int read;
						while ((read = zis.read(buffer)) != -1) {
							totalBytes += read;
							if (totalBytes > maxUncompressedBytes) {
								throw new ExplicitException(
										"Archive exceeds maximum uncompressed size limit (" + maxUncompressedBytes + " bytes)");
							}
							out.write(buffer, 0, read);
						}
					}
				}
			}
		} catch (ExplicitException e) {
			throw e;
		} catch (IOException e) {
			throw new ExplicitException("Failed to extract archive: " + e.getMessage(), e);
		}
	}

	private void ensureDirectoryNoSymlinks(Path canonicalRoot, Path directory) throws IOException {
		if (directory == null || directory.equals(canonicalRoot))
			return;
		Path current = canonicalRoot;
		for (Path part : canonicalRoot.relativize(directory)) {
			current = current.resolve(part);
			if (Files.isSymbolicLink(current)) {
				throw new ExplicitException("Symbolic links are not permitted in archive paths: " + current);
			}
			if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
				if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS))
					throw new ExplicitException("Archive directory conflicts with file: " + current);
			} else {
				Files.createDirectory(current);
			}
		}
	}

	private void restoreDatabase(File dataDir) {
		dataService.migrateData(dataDir);

		try (var conn = dataService.openConnection()) {
			callWithTransaction(conn, () -> {
				var dbDataVersion = dataService.checkDataVersion(conn, true);

				if (dbDataVersion != null)
					dataService.cleanDatabase(conn);

				dataService.createTables(conn);
				return null;
			});
		} catch (SQLException e) {
			throw new RuntimeException(e);
		}

		dataService.importData(dataDir);

		try (var conn = dataService.openConnection()) {
			callWithTransaction(conn, () -> {
				dataService.applyConstraints(conn);
				return null;
			});
		} catch (SQLException e) {
			throw new RuntimeException(e);
		}
	}

	void restoreSite(File archivedSiteDir) {
		if (!archivedSiteDir.exists())
			throw new ExplicitException("Archive does not contain site data");

		var siteDir = Bootstrap.getSiteDir();
		FileUtils.createDir(siteDir);
		String backupToken = UUID.randomUUID().toString();
		List<String> segments = List.of(PROJECTS_DIR, ASSETS_DIR, LIB_DIR);
		List<String> movedBackups = new ArrayList<>();
		boolean committed = false;

		try {
			for (String segment : segments) {
				File live = new File(siteDir, segment);
				if (Files.exists(live.toPath(), LinkOption.NOFOLLOW_LINKS)) {
					File backup = new File(siteDir, ".restore-backup-" + backupToken + "-" + segment);
					Files.move(live.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
					movedBackups.add(segment);
				}
			}

			for (String segment : segments) {
				copyIfExists(new File(archivedSiteDir, segment), new File(siteDir, segment));
			}
			committed = true;
		} catch (IOException | RuntimeException e) {
			for (String segment : segments) {
				FileUtils.deletePath(new File(siteDir, segment));
			}
			for (String segment : movedBackups) {
				File backup = new File(siteDir, ".restore-backup-" + backupToken + "-" + segment);
				File live = new File(siteDir, segment);
				if (Files.exists(backup.toPath(), LinkOption.NOFOLLOW_LINKS)) {
					try {
						Files.move(backup.toPath(), live.toPath(), StandardCopyOption.REPLACE_EXISTING);
					} catch (IOException rollbackError) {
						e.addSuppressed(rollbackError);
					}
				}
			}
			if (e instanceof RuntimeException runtime)
				throw runtime;
			throw new RuntimeException(e);
		} finally {
			if (committed) {
				for (String segment : movedBackups) {
					FileUtils.deletePath(new File(siteDir, ".restore-backup-" + backupToken + "-" + segment));
				}
			}
		}
	}

	private void writeManifest(File tempDir, File dbDir, File projectsDir, File assetsDir, File libDir,
			RepositoryArchiveMode repositoryMode) throws IOException {
		var manifest = new InstanceArchiveManifest();
		manifest.setCreatedAt(System.currentTimeMillis());
		manifest.setVersion(loadVersion());
		manifest.setRepositoryMode(repositoryMode);
		manifest.setSegmentChecksums(new LinkedHashMap<>());
		manifest.getSegmentChecksums().put(DB_DIR, checksumOf(dbDir));
		manifest.getSegmentChecksums().put(SITE_DIR + "/" + PROJECTS_DIR, checksumOf(projectsDir));
		manifest.getSegmentChecksums().put(SITE_DIR + "/" + ASSETS_DIR, checksumOf(assetsDir));
		manifest.getSegmentChecksums().put(SITE_DIR + "/" + LIB_DIR, checksumOf(libDir));
		objectMapper.writerWithDefaultPrettyPrinter().writeValue(new File(tempDir, MANIFEST), manifest);
	}

	private void validateManifestMetadata(InstanceArchiveManifest manifest) {
		if (!"full-instance-archive".equals(manifest.getType()))
			throw new ExplicitException("Unsupported archive type: " + manifest.getType());
		if (manifest.getFormatVersion() != InstanceArchiveManifest.CURRENT_FORMAT_VERSION) {
			throw new ExplicitException("Unsupported archive format version: " + manifest.getFormatVersion());
		}
		if (!manifest.isDatabaseIncluded())
			throw new ExplicitException("Archive does not include database data");
		if (!manifest.isSiteIncluded())
			throw new ExplicitException("Archive does not include site data");
		if (manifest.getSegmentChecksums() == null || manifest.getSegmentChecksums().isEmpty())
			throw new ExplicitException("Archive segment checksums not found");
	}

	private InstanceArchiveManifest readManifest(File tempDir) {
		var manifestFile = new File(tempDir, MANIFEST);
		if (!manifestFile.exists())
			throw new ExplicitException("Archive manifest not found");

		try {
			var manifest = objectMapper.readValue(manifestFile, InstanceArchiveManifest.class);
			validateManifestMetadata(manifest);
			if (!new File(tempDir, DB_DIR).exists())
				throw new ExplicitException("Archive database segment not found");
			if (!new File(tempDir, SITE_DIR).exists())
				throw new ExplicitException("Archive site segment not found");
			if (!new File(tempDir, SITE_DIR + "/" + PROJECTS_DIR).exists())
				throw new ExplicitException("Archive projects segment not found");
			if (!new File(tempDir, SITE_DIR + "/" + ASSETS_DIR).exists())
				throw new ExplicitException("Archive assets segment not found");
			if (!new File(tempDir, SITE_DIR + "/" + LIB_DIR).exists())
				throw new ExplicitException("Archive lib segment not found");
			return manifest;
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	private void validateVersion(InstanceArchiveManifest manifest) {
		var currentVersion = loadVersion();
		if (manifest.getVersion() != null && currentVersion != null && !manifest.getVersion().equals(currentVersion)) {
			throw new ExplicitException("Archive version " + manifest.getVersion() + " does not match current instance version " + currentVersion);
		}
	}

	private void validateChecksums(File tempDir, InstanceArchiveManifest manifest) {
		validateChecksum(tempDir, manifest, DB_DIR, new File(tempDir, DB_DIR));
		validateChecksum(tempDir, manifest, SITE_DIR + "/" + PROJECTS_DIR, new File(tempDir, SITE_DIR + "/" + PROJECTS_DIR));
		validateChecksum(tempDir, manifest, SITE_DIR + "/" + ASSETS_DIR, new File(tempDir, SITE_DIR + "/" + ASSETS_DIR));
		validateChecksum(tempDir, manifest, SITE_DIR + "/" + LIB_DIR, new File(tempDir, SITE_DIR + "/" + LIB_DIR));
	}

	private void validateChecksum(File tempDir, InstanceArchiveManifest manifest, String key, File segmentDir) {
		var expected = manifest.getSegmentChecksums().get(key);
		if (expected == null)
			throw new ExplicitException("Archive checksum missing for segment: " + key);
		var actual = checksumOf(segmentDir);
		if (!expected.equals(actual))
			throw new ExplicitException("Archive checksum mismatch for segment: " + key);
	}

	private String checksumOf(File directory) {
		try {
			var digest = MessageDigest.getInstance("SHA-256");
			updateDigest(digest, directory, "");
			return java.util.HexFormat.of().formatHex(digest.digest());
		} catch (IOException | NoSuchAlgorithmException e) {
			throw new RuntimeException(e);
		}
	}

	private void updateDigest(MessageDigest digest, File file, String relativePath) throws IOException {
		assertNotSymlink(file);
		if (file.isDirectory()) {
			digest.update(("D:" + relativePath + "\n").getBytes(StandardCharsets.UTF_8));
			var children = file.listFiles();
			if (children == null)
				throw new ExplicitException("Unable to list archive segment: " + file.getAbsolutePath());
			Arrays.sort(children, (left, right) -> left.getName().compareTo(right.getName()));
			for (var child : children) {
				var childPath = relativePath.isEmpty() ? child.getName() : relativePath + "/" + child.getName();
				updateDigest(digest, child, childPath);
			}
		} else {
			digest.update(("F:" + relativePath + ":" + file.length() + "\n").getBytes(StandardCharsets.UTF_8));
			try (var input = new FileInputStream(file)) {
				var buffer = new byte[8192];
				int count;
				while ((count = input.read(buffer)) != -1)
					digest.update(buffer, 0, count);
			}
		}
	}

	private void copyProjects(File sourceProjectsDir, File targetProjectsDir, RepositoryArchiveMode repositoryMode)
			throws IOException {
		if (repositoryMode == RepositoryArchiveMode.FULL) {
			copyIfExists(sourceProjectsDir, targetProjectsDir);
			return;
		}

		FileUtils.deletePath(targetProjectsDir);
		FileUtils.createDir(targetProjectsDir);
		if (!Files.exists(sourceProjectsDir.toPath(), LinkOption.NOFOLLOW_LINKS))
			return;
		assertNotSymlink(sourceProjectsDir);

		var projectDirs = sourceProjectsDir.listFiles();
		if (projectDirs == null)
			throw new ExplicitException("Unable to list projects segment: " + sourceProjectsDir.getAbsolutePath());
		Arrays.sort(projectDirs, (left, right) -> left.getName().compareTo(right.getName()));
		for (var sourceProjectDir : projectDirs) {
			assertNotSymlink(sourceProjectDir);
			var targetProjectDir = new File(targetProjectsDir, sourceProjectDir.getName());
			if (sourceProjectDir.isDirectory())
				copyProjectDir(sourceProjectDir, targetProjectDir, repositoryMode);
			else
				copyPath(sourceProjectDir, targetProjectDir);
		}
	}

	private void copyProjectDir(File sourceProjectDir, File targetProjectDir, RepositoryArchiveMode repositoryMode)
			throws IOException {
		assertNotSymlink(sourceProjectDir);
		FileUtils.createDir(targetProjectDir);
		var children = sourceProjectDir.listFiles();
		if (children == null)
			throw new ExplicitException("Unable to list project storage: " + sourceProjectDir.getAbsolutePath());
		Arrays.sort(children, (left, right) -> left.getName().compareTo(right.getName()));
		for (var child : children) {
			assertNotSymlink(child);
			var targetChild = new File(targetProjectDir, child.getName());
			if (repositoryMode == RepositoryArchiveMode.SHALLOW && child.isDirectory() && child.getName().equals("git"))
				copyShallowGitDir(child, targetChild);
			else
				copyPath(child, targetChild);
		}
	}

	private void copyShallowGitDir(File sourceGitDir, File targetGitDir) throws IOException {
		assertNotSymlink(sourceGitDir);
		if (!isGitDir(sourceGitDir)) {
			copyPath(sourceGitDir, targetGitDir);
			return;
		}

		FileUtils.deletePath(targetGitDir);
		FileUtils.createDir(targetGitDir.getParentFile());
		var git = GitUtils.newGit().workingDir(targetGitDir.getParentFile());
		git.addArgs("-c", "core.hooksPath=/dev/null", "-c", "protocol.allow=never",
				"-c", "protocol.file.allow=always",
				"clone", "--bare", "--depth", "1", "--no-single-branch", "--no-local",
				sourceGitDir.toURI().toString(), targetGitDir.getName());
		git.execute(new LineConsumer() {

			@Override
			public void consume(String line) {
				logger.trace(line);
			}

		}, new LineConsumer() {

			@Override
			public void consume(String line) {
				if (line.startsWith("Cloning into ") || line.equals("done."))
					logger.trace(line);
				else if (line.contains("empty repository"))
					logger.warn(line);
				else
					logger.error(line);
			}

		}).checkReturnCode();

		copyIfExists(new File(sourceGitDir, "hooks"), new File(targetGitDir, "hooks"));
		copyIfExists(new File(sourceGitDir, "lfs"), new File(targetGitDir, "lfs"));
	}

	private boolean isGitDir(File gitDir) {
		return new File(gitDir, "HEAD").exists() && new File(gitDir, "objects").exists();
	}

	private void assertNotSymlink(File file) {
		if (Files.isSymbolicLink(file.toPath())) {
			throw new ExplicitException("Symbolic links are not permitted in instance archives: " + file.getPath());
		}
	}

	void copyPath(File source, File target) throws IOException {
		assertNotSymlink(source);
		if (source.isDirectory()) {
			FileUtils.createDir(target);
			var children = source.listFiles();
			if (children == null)
				throw new ExplicitException("Unable to list directory: " + source.getAbsolutePath());
			for (var child : children) {
				copyPath(child, new File(target, child.getName()));
			}
		} else if (Files.isRegularFile(source.toPath(), LinkOption.NOFOLLOW_LINKS)) {
			FileUtils.copyFile(source, target);
		} else {
			throw new ExplicitException("Unsupported special file in instance archive: " + source.getPath());
		}
	}

	private void copyIfExists(File source, File target) throws IOException {
		FileUtils.deletePath(target);
		if (Files.isSymbolicLink(source.toPath())) {
			throw new ExplicitException("Symbolic links are not permitted in instance archives: " + source.getPath());
		}
		if (source.exists()) {
			copyPath(source, target);
		} else {
			FileUtils.createDir(target);
		}
	}

	private String loadVersion() {
		var releasePropsFile = new File(Bootstrap.installDir, "release.properties");
		if (!releasePropsFile.exists())
			return null;

		Properties props = FileUtils.loadProperties(releasePropsFile);
		return props.getProperty("version");
	}

}
