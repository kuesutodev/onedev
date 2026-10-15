package io.onedev.server.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
		Files.writeString(temporary.resolve("release.properties"), "version=16.9.1\n");
	}

	@AfterEach
	void restoreInstallDir() {
		Bootstrap.installDir = originalInstallDir;
	}

	@Test
	void readsExistingArchiveFormatAndRepositoryMode() throws Exception {
		var archive = archive("16.9.1", RepositoryArchiveMode.FULL, false);
		var manifest = manager.verifyArchive(archive);
		assertEquals("16.9.1", manifest.getVersion());
		assertEquals(RepositoryArchiveMode.FULL, manifest.getRepositoryMode());
		assertEquals(RepositoryArchiveMode.SHALLOW,
				manager.verifyArchive(archive("16.9.1", RepositoryArchiveMode.SHALLOW, false)).getRepositoryMode());
	}

	@Test
	void rejectsCorruptSegmentBeforeRestoreMutatesDatabase() throws Exception {
		var archive = archive("16.9.1", RepositoryArchiveMode.FULL, true);
		var failure = assertThrows(ExplicitException.class, () -> manager.restoreArchive(archive));
		assertTrue(failure.getMessage().contains("checksum mismatch for segment: db"));
	}

	@Test
	void rejectsCrossVersionRestoreBeforeDatabaseMigration() throws Exception {
		var archive = archive("14.1.9", RepositoryArchiveMode.FULL, false);
		var failure = assertThrows(ExplicitException.class, () -> manager.restoreArchive(archive));
		assertTrue(failure.getMessage().contains("does not match current instance version"));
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
