package com.deepseekharness.app.appforge;

import com.android.apksig.ApkVerifier;
import com.android.apksig.apk.ApkUtils;
import com.android.apksig.internal.apk.AndroidBinXmlParser;
import com.android.apksig.util.DataSources;
import com.deepseekharness.app.backup.BackupArchive;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 只检查一个已选 APK 组合，不依据归档文件名推断设备选片。 */
public final class AppForgeApkSetInspector {
  private static final int MAX_COMPONENTS = 64;
  private static final String ANDROID = "http://schemas.android.com/apk/res/android";
  private static final String INVALID = "APPFORGE_APKSET_COMPONENT_INVALID";
  private static final String MANIFEST = "APPFORGE_APKSET_MANIFEST";
  private static final String SIGNATURE = "APPFORGE_APKSET_SIGNATURE";
  private static final String IDENTITY = "APPFORGE_APKSET_IDENTITY_MISMATCH";
  private static final String DEPENDENCY = "APPFORGE_APKSET_DEPENDENCY";
  private static final String TARGETING = "APPFORGE_APKSET_TARGETING_UNSUPPORTED";

  public record Identity(String packageName, long versionCode, List<String> signerSha256, List<String> splits) {}
  public record Result(Identity identity, String errorCode) {}
  record Component(String packageName, long versionCode, List<String> signers, String split,
      boolean feature, String dependency) {}

  private AppForgeApkSetInspector() {}

  interface MemberVisitor {
    void accept(Path copy, Component component) throws IOException;
  }

  static Result inspect(Path archive, AppForgeApkStore.ApkSet set, int sdk,
      AppForgeHarnessJob.Cancellation cancellation) throws AppForgeHarnessJob.Cancelled {
    return inspect(archive, set, sdk, cancellation, (copy, member) -> {});
  }

  static Result inspect(Path archive, AppForgeApkStore.ApkSet set, int sdk,
      AppForgeHarnessJob.Cancellation cancellation, MemberVisitor visitor) throws AppForgeHarnessJob.Cancelled {
    if (set.apkEntries().size() > MAX_COMPONENTS) return new Result(null, "APPFORGE_APKSET_LIMIT");
    try (var zip = new ZipFile(archive.toFile())) {
      var components = new ArrayList<Component>();
      for (String name : set.apkEntries()) {
        cancellation.check();
        Path copy = Files.createTempFile(archive.getParent(), ".component-", ".apk");
        try {
          copyComponent(zip, zip.getEntry(name), copy, cancellation);
          var member = component(copy, sdk);
          try {
            visitor.accept(copy, member);
          } catch (IOException writeFailure) {
            throw new Rejected("APPFORGE_APKSET_SESSION_WRITE_FAILED");
          }
          components.add(member);
        } finally {
          Files.deleteIfExists(copy);
        }
      }
      cancellation.check();
      return new Result(combine(components), "");
    } catch (AppForgeHarnessJob.Cancelled cancelled) {
      throw cancelled;
    } catch (Rejected invalid) {
      return new Result(null, invalid.getMessage());
    } catch (Exception invalid) {
      return new Result(null, INVALID);
    }
  }

  private static void copyComponent(ZipFile zip, ZipEntry entry, Path destination,
      AppForgeHarnessJob.Cancellation cancellation) throws IOException {
    if (entry == null || entry.getSize() <= 0 || entry.getSize() > AppForgeHarnessJob.MAX_APK_BYTES)
      throw new Rejected("APPFORGE_APKSET_LIMIT");
    var crc = new CRC32();
    long remaining = entry.getSize();
    try (var input = zip.getInputStream(entry); var output = Files.newOutputStream(destination)) {
      byte[] buffer = new byte[64 * 1024];
      for (int count; (count = input.read(buffer)) != -1; ) {
        cancellation.check();
        remaining -= count;
        if (remaining < 0) throw new Rejected(INVALID);
        crc.update(buffer, 0, count);
        output.write(buffer, 0, count);
      }
    }
    if (remaining != 0 || crc.getValue() != entry.getCrc()) throw new Rejected(INVALID);
  }

  private static Component component(Path apk, int sdk) throws Exception {
    if (AppForgeApkStore.inspectDocumentArchive(apk) != null) throw new Rejected(INVALID);
    try (var file = new RandomAccessFile(apk.toFile(), "r")) {
      var manifest = ApkUtils.getAndroidManifest(DataSources.asDataSource(file));
      if (ApkUtils.getMinSdkVersionFromBinaryAndroidManifest(manifest.duplicate()) > sdk)
        throw new Rejected("APPFORGE_APKSET_SDK");
      String pkg = ApkUtils.getPackageNameFromBinaryAndroidManifest(manifest.duplicate());
      long version = ApkUtils.getLongVersionCodeFromBinaryAndroidManifest(manifest.duplicate());
      if (pkg == null || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+"))
        throw new Rejected(MANIFEST);
      var xml = new AndroidBinXmlParser(manifest);
      String split = "", configFor = "", usesSplit = "";
      boolean feature = false;
      while (xml.next() != AndroidBinXmlParser.EVENT_END_DOCUMENT) {
        if (xml.getEventType() != AndroidBinXmlParser.EVENT_START_ELEMENT) continue;
        if (!attribute(xml, ANDROID, "requiredSplitTypes").isEmpty()
            || !attribute(xml, ANDROID, "splitTypes").isEmpty())
          throw new Rejected(TARGETING);
        if (xml.getDepth() == 1 && "manifest".equals(xml.getName())) {
          split = attribute(xml, "", "split");
          configFor = attribute(xml, "", "configForSplit");
          feature = "true".equals(attribute(xml, ANDROID, "isFeatureSplit"));
        }
        if (xml.getDepth() == 2 && "uses-split".equals(xml.getName())) {
          String name = attribute(xml, ANDROID, "name");
          if (!validSplit(name)) throw new Rejected(MANIFEST);
          if (!usesSplit.isEmpty()) throw new Rejected(TARGETING);
          usesSplit = name;
        }
      }
      if ((!split.isEmpty() && !validSplit(split)) || (!configFor.isEmpty() && !validSplit(configFor))
          || (split.isEmpty() && feature) || (feature && !configFor.isEmpty())
          || (split.isEmpty() && !configFor.isEmpty()))
        throw new Rejected(MANIFEST);
      if (!feature && !usesSplit.isEmpty()) throw new Rejected(TARGETING);
      var verified = new ApkVerifier.Builder(apk.toFile()).setMinCheckedPlatformVersion(sdk)
          .setMaxCheckedPlatformVersion(sdk).build().verify();
      if (!verified.isVerified() || verified.getSignerCertificates().isEmpty()) throw new Rejected(SIGNATURE);
      var signers = new ArrayList<String>();
      for (var cert : verified.getSignerCertificates())
        signers.add(BackupArchive.hex(AppForgeAppInventory.sha256().digest(cert.getEncoded())));
      signers.sort(String::compareTo);
      return new Component(pkg, version, List.copyOf(signers), split, feature, feature ? usesSplit : configFor);
    }
  }

  private static String attribute(AndroidBinXmlParser xml, String namespace, String name) throws Exception {
    for (int i = 0; i < xml.getAttributeCount(); i++) {
      String actual = xml.getAttributeNamespace(i);
      if (namespace.equals(actual == null ? "" : actual) && name.equals(xml.getAttributeName(i)))
        return xml.getAttributeStringValue(i);
    }
    return "";
  }

  private static boolean validSplit(String name) {
    return name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");
  }

  static Identity combine(List<Component> parts) throws IOException {
    var byName = new TreeMap<String, Component>();
    for (var part : parts) {
      if (byName.putIfAbsent(part.split(), part) != null)
        throw new Rejected("APPFORGE_APKSET_DUPLICATE");
    }
    var base = byName.get("");
    if (base == null || byName.size() < 2) throw new Rejected("APPFORGE_APKSET_BASE_OR_SPLIT_MISSING");
    for (var part : parts) {
      if (!base.packageName().equals(part.packageName()) || base.versionCode() != part.versionCode()
          || !base.signers().equals(part.signers())) throw new Rejected(IDENTITY);
    }
    var checked = new HashSet<String>();
    var visiting = new HashSet<String>();
    for (var part : parts) checkDependencies(part, byName, visiting, checked);
    byName.remove("");
    return new Identity(base.packageName(), base.versionCode(), base.signers(), List.copyOf(byName.keySet()));
  }

  private static void checkDependencies(Component part, Map<String, Component> parts,
      HashSet<String> visiting, HashSet<String> checked) throws IOException {
    if (checked.contains(part.split())) return;
    if (!visiting.add(part.split())) throw new Rejected(DEPENDENCY);
    if (!part.dependency().isEmpty()) {
      var dependency = parts.get(part.dependency());
      if (dependency == null || !dependency.feature()) throw new Rejected(DEPENDENCY);
      checkDependencies(dependency, parts, visiting, checked);
    }
    visiting.remove(part.split());
    checked.add(part.split());
  }

  private static final class Rejected extends IOException {
    Rejected(String code) { super(code); }
  }
}
