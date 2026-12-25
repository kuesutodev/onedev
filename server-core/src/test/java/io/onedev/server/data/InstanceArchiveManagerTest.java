package io.onedev.server.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.onedev.commons.bootstrap.Bootstrap;
import io.onedev.commons.utils.ExplicitException;

class InstanceArchiveManagerTest {

	@TempDir
	Path temporary;

	private File originalInstallDir;
	private final ObjectMapper mapper = new ObjectMapper();
	// Preflight must finish before touching the database; any accidental access fails the test.
	private final InstanceArchiveManager manager = new InstanceArchiveManager(null, mapper);

	@BeforeEach
	void setInstallDir() throws Exception {
		originalInstallDir = Bootstrap.installDir;
		Bootstrap.installDir = temporary.toFile();
		Files.writeString(temporary.resolve("release.properties"), "version=17.2.13\n");
	}

	@AfterEach
	void restoreInstallDir() {
		Bootstrap.installDir = originalInstallDir;
	}

	@Test
	void readsExistingArchiveFormatAndRepositoryMode() throws Exception {
		var archive = archive("17.2.13", RepositoryArchiveMode.FULL, false);
		var manifest = manager.verifyArchive(archive);
		assertEquals("17.2.13", manifest.getVersion());
		assertEquals(RepositoryArchiveMode.FULL, manifest.getRepositoryMode());
		assertEquals(RepositoryArchiveMode.SHALLOW,
				manager.verifyArchive(archive("17.2.13", RepositoryArchiveMode.SHALLOW, false)).getRepositoryMode());
	}

	@Test
	void rejectsCorruptSegmentBeforeRestoreMutatesDatabase() throws Exception {
		var archive = archive("17.2.13", RepositoryArchiveMode.FULL, true);
		var failure = assertThrows(ExplicitException.class, () -> manager.restoreArchive(archive));
		assertTrue(failure.getMessage().contains("checksum mismatch for segment: db"));
	}

	@Test
	void rejectsCrossVersionRestoreBeforeDatabaseMigration() throws Exception {
		var archive = archive("16.9.1", RepositoryArchiveMode.FULL, false);
		var failure = assertThrows(ExplicitException.class, () -> manager.restoreArchive(archive));
		assertTrue(failure.getMessage().contains("does not match current instance version"));
	}

	@Test
	void rejectsZipSlipTraversalDrivePathsAndCompressionBombs() throws Exception {
		for (var unsafeEntry : new String[] {"../escape.txt", "site/../../escape.txt", "/etc/passwd",
				"site\\escape.txt", "C:escape.txt"}) {
			var file = Files.createTempFile(temporary, "unsafe-", ".zip").toFile();
			try (var zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
				zip.putNextEntry(new ZipEntry(unsafeEntry));
				zip.write("bad".getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
			assertThrows(ExplicitException.class, () -> manager.verifyArchive(file));
		}

		var boundedManager = new InstanceArchiveManager(null, mapper, 4, 128);
		var oversized = Files.createTempFile(temporary, "bomb-", ".zip").toFile();
		try (var zip = new ZipOutputStream(Files.newOutputStream(oversized.toPath()))) {
			zip.putNextEntry(new ZipEntry("db/huge.xml"));
			zip.write(new byte[512]);
			zip.closeEntry();
		}
		var sizeError = assertThrows(ExplicitException.class, () -> boundedManager.verifyArchive(oversized));
		assertTrue(sizeError.getMessage().contains("maximum uncompressed size"));

		var tooManyEntries = Files.createTempFile(temporary, "entries-", ".zip").toFile();
		try (var zip = new ZipOutputStream(Files.newOutputStream(tooManyEntries.toPath()))) {
			for (int i = 0; i < 6; i++) {
				zip.putNextEntry(new ZipEntry("db/f" + i + ".xml"));
				zip.write(new byte[] {'x'});
				zip.closeEntry();
			}
		}
		var entryError = assertThrows(ExplicitException.class, () -> boundedManager.verifyArchive(tooManyEntries));
		assertTrue(entryError.getMessage().contains("maximum entry count"));
	}

	@Test
	void rejectsSymlinksAndRollsBackLiveSiteDirectoriesOnFailure() throws Exception {
		var siteDir = temporary.resolve("site");
		Files.createDirectories(siteDir.resolve("projects/1"));
		Files.createDirectories(siteDir.resolve("assets"));
		Files.createDirectories(siteDir.resolve("lib"));
		Files.writeString(siteDir.resolve("projects/1/keep.txt"), "original-project");
		Files.writeString(siteDir.resolve("assets/logo.svg"), "original-logo");

		var stagedSite = temporary.resolve("staged-site");
		Files.createDirectories(stagedSite.resolve("projects/1"));
		Files.createDirectories(stagedSite.resolve("assets"));
		Files.writeString(stagedSite.resolve("projects/1/keep.txt"), "replacement-project");
		Files.writeString(stagedSite.resolve("assets/logo.svg"), "replacement-logo");
		// Plant a symlink in the 3rd segment (lib) to force a mid-restore failure after projects & assets copied.
		Files.createDirectories(stagedSite.resolve("lib"));
		Files.createSymbolicLink(stagedSite.resolve("lib/escape.jar"), temporary.resolve("release.properties"));

		assertThrows(ExplicitException.class, () -> manager.restoreSite(stagedSite.toFile()));
		assertEquals("original-project", Files.readString(siteDir.resolve("projects/1/keep.txt")));
		assertEquals("original-logo", Files.readString(siteDir.resolve("assets/logo.svg")));
		assertFalse(Files.exists(siteDir.resolve("lib/escape.jar")));
	}

	@Test
	void enforcesOwnerOnlyPermissionsOnPrivateStagingAndExportedArchives() throws Exception {
		var dataService = mock(DataService.class);
		doAnswer(invocation -> {
			File exportDir = invocation.getArgument(0);
			Files.writeString(exportDir.toPath().resolve("Settings.xml"), "<secret/>");
			return null;
		}).when(dataService).exportData(any(File.class));

		var exportManager = new InstanceArchiveManager(dataService, mapper);
		var stagingDir = exportManager.createPrivateTempDir("perm-check");
		var exportedZip = temporary.resolve("backups/private-backup.zip").toFile();
		try {
			assertTrue(stagingDir.toPath().startsWith(temporary.resolve("temp")));
			exportManager.exportArchive(exportedZip, RepositoryArchiveMode.FULL);
			assertTrue(exportedZip.isFile());
			if (Files.getFileAttributeView(exportedZip.toPath(), PosixFileAttributeView.class) != null) {
				assertEquals("rwx------",
						PosixFilePermissions.toString(Files.getPosixFilePermissions(stagingDir.toPath())));
				assertEquals("rwx------",
						PosixFilePermissions.toString(Files.getPosixFilePermissions(temporary.resolve("temp"))));
				assertEquals("rw-------",
						PosixFilePermissions.toString(Files.getPosixFilePermissions(exportedZip.toPath())));
			}
		} finally {
			Files.deleteIfExists(stagingDir.toPath());
		}
	}

	@Test
	void preflightsManifestVersionBeforeExtractingSegmentsAndRejectsUnwhitelistedEntries() throws Exception {
		// Wrong-version manifest placed after a huge db entry must fail on version preflight BEFORE extracting db/huge.xml
		var wrongVersionManifest = new InstanceArchiveManifest();
		wrongVersionManifest.setVersion("16.9.1");
		wrongVersionManifest.setRepositoryMode(RepositoryArchiveMode.FULL);
		var checksums = new LinkedHashMap<String, String>();
		checksums.put("db", sha256("D:\n"));
		wrongVersionManifest.setSegmentChecksums(checksums);
		byte[] manifestBytes = mapper.writeValueAsBytes(wrongVersionManifest);

		var boundedManager = new InstanceArchiveManager(null, mapper, 16, manifestBytes.length + 64);
		var mismatchedWithLargePayload = Files.createTempFile(temporary, "preflight-version-", ".zip").toFile();
		try (var zip = new ZipOutputStream(Files.newOutputStream(mismatchedWithLargePayload.toPath()))) {
			zip.putNextEntry(new ZipEntry("db/huge.xml"));
			zip.write(new byte[manifestBytes.length + 512]);
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("manifest.json"));
			zip.write(manifestBytes);
			zip.closeEntry();
		}
		var preflightError = assertThrows(ExplicitException.class,
				() -> boundedManager.restoreArchive(mismatchedWithLargePayload));
		assertTrue(preflightError.getMessage().contains("does not match current instance version"));

		// Unexpected top-level or non-segment entries are rejected immediately
		for (var unexpectedEntry : new String[] {"unexpected.txt", "bin/server.sh", "site/conf/wrapper.conf"}) {
			var file = Files.createTempFile(temporary, "unexpected-", ".zip").toFile();
			try (var zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
				zip.putNextEntry(new ZipEntry(unexpectedEntry));
				zip.write("bad".getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
			var segmentError = assertThrows(ExplicitException.class, () -> manager.verifyArchive(file));
			assertTrue(segmentError.getMessage().contains("outside permitted segments"));
		}
	}

	private File archive(String version, RepositoryArchiveMode mode, boolean corrupt) throws Exception {
		var manifest = new InstanceArchiveManifest();
		manifest.setVersion(version);
		manifest.setRepositoryMode(mode);
		var checksums = new LinkedHashMap<String, String>();
		// Historical v1 checksum framing: directory entry then filename, byte length, and bytes.
		checksums.put("db", sha256("D:\nF:users.xml:8\n<users/>"));
		for (var segment : new String[] {"site/projects", "site/assets", "site/lib"})
			checksums.put(segment, sha256("D:\n"));
		manifest.setSegmentChecksums(checksums);
		var file = Files.createTempFile(temporary, "archive-", ".zip").toFile();
		try (var zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
			for (var directory : new String[] {"db/", "site/", "site/projects/", "site/assets/", "site/lib/"}) {
				zip.putNextEntry(new ZipEntry(directory));
				zip.closeEntry();
			}
			zip.putNextEntry(new ZipEntry("db/users.xml"));
			zip.write((corrupt ? "<changed/>" : "<users/>").getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("manifest.json"));
			zip.write(mapper.writeValueAsBytes(manifest));
			zip.closeEntry();
		}
		return file;
	}

	private String sha256(String value) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(value.getBytes(StandardCharsets.UTF_8)));
	}
}
