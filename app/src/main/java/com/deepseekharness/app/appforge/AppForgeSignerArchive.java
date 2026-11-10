package com.deepseekharness.app.appforge;

import com.deepseekharness.app.backup.BackupControl;
import com.deepseekharness.app.backup.PortableBackupCrypto;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Date;
import org.bouncycastle.asn1.ASN1Encodable;
import org.bouncycastle.asn1.ASN1Integer;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERNull;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.Time;
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator;

/** 加密归档只包含 AppForge 改造签名的密钥和单张证书。 */
final class AppForgeSignerArchive {
  static final int LIMIT = 16 * 1024;
  private static final int ENTRY_LIMIT = 4096;
  private static final byte[] ID = "APPFORGE-SIGNER-1".getBytes(StandardCharsets.US_ASCII);
  private static final String SIGNATURE = "SHA256withRSA";

  private AppForgeSignerArchive() {}

  static KeyStore.PrivateKeyEntry generate() throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    var pair = generator.generateKeyPair();
    var name = new X500Name("CN=AppForge Portable APK");
    var algorithm = new AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE);
    long now = System.currentTimeMillis();
    var tbs = new V3TBSCertificateGenerator();
    tbs.setSerialNumber(new ASN1Integer(new BigInteger(128, new SecureRandom()).setBit(127)));
    tbs.setSignature(algorithm);
    tbs.setIssuer(name);
    tbs.setSubject(name);
    tbs.setStartDate(new Time(new Date(now - 86_400_000)));
    tbs.setEndDate(new Time(new Date(now + 30L * 365 * 86_400_000)));
    tbs.setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.getPublic().getEncoded()));
    var body = tbs.generateTBSCertificate();
    var signer = Signature.getInstance(SIGNATURE);
    signer.initSign(pair.getPrivate());
    signer.update(body.getEncoded());
    byte[] cert = new DERSequence(new ASN1Encodable[]{body, algorithm, new DERBitString(signer.sign())}).getEncoded();
    return new KeyStore.PrivateKeyEntry(pair.getPrivate(), new Certificate[]{certificate(cert)});
  }

  static byte[] encrypt(KeyStore.PrivateKeyEntry signer, char[] password) throws Exception {
    requirePassword(password);
    byte[] cert = signer.getCertificate().getEncoded();
    byte[] key = signer.getPrivateKey().getEncoded();
    if (key == null) throw new IOException("APPFORGE_SIGNER_DEVICE_ONLY");
    try {
      if (key.length > ENTRY_LIMIT || cert.length > ENTRY_LIMIT)
        throw new IOException("APPFORGE_SIGNER_BACKUP_INVALID");
      byte[] plain = ByteBuffer.allocate(ID.length + 8 + key.length + cert.length)
          .put(ID).putInt(cert.length).put(cert).putInt(key.length).put(key).array();
      try {
        var encrypted = new ByteArrayOutputStream();
        PortableBackupCrypto.encrypt(new ByteArrayInputStream(plain), encrypted, password, new BackupControl(null));
        return encrypted.toByteArray();
      } finally {
        Arrays.fill(plain, (byte) 0);
      }
    } finally {
      Arrays.fill(key, (byte) 0);
    }
  }

  static KeyStore.PrivateKeyEntry decrypt(byte[] bytes, char[] password) throws Exception {
    requirePassword(password);
    if (bytes.length > LIMIT) throw new IOException("APPFORGE_SIGNER_BACKUP_INVALID");
    var plain = new Plaintext();
    byte[] key = null;
    try {
      PortableBackupCrypto.decrypt(new ByteArrayInputStream(bytes), plain, password, new BackupControl(null));
      var data = plain.input();
      byte[] id = new byte[ID.length];
      data.readFully(id);
      if (!Arrays.equals(ID, id)) throw new IOException();
      var cert = certificate(field(data));
      key = field(data);
      if (data.read() != -1 || !(cert.getPublicKey() instanceof RSAPublicKey publicKey)
          || publicKey.getModulus().bitLength() != 2048) throw new IOException();
      var privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(key));
      cert.verify(publicKey);
      var signature = Signature.getInstance(SIGNATURE);
      signature.initSign(privateKey);
      signature.update(ID);
      byte[] signed = signature.sign();
      signature.initVerify(publicKey);
      signature.update(ID);
      if (!signature.verify(signed)) throw new IOException();
      return new KeyStore.PrivateKeyEntry(privateKey, new Certificate[]{cert});
    } catch (Exception invalid) {
      throw new IOException("APPFORGE_SIGNER_BACKUP_INVALID");
    } finally {
      plain.clear();
      if (key != null) Arrays.fill(key, (byte) 0);
    }
  }

  private static X509Certificate certificate(byte[] encoded) throws Exception {
    var input = new ByteArrayInputStream(encoded);
    var cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input);
    if (input.available() != 0) throw new IOException();
    return cert;
  }

  private static byte[] field(DataInputStream data) throws IOException {
    int size = data.readInt();
    if (size < 1 || size > ENTRY_LIMIT || size > data.available()) throw new IOException();
    byte[] bytes = new byte[size];
    data.readFully(bytes);
    return bytes;
  }

  private static void requirePassword(char[] password) throws IOException {
    if (password == null || password.length < 12 || password.length > 128)
      throw new IOException("APPFORGE_SIGNER_PASSWORD_LENGTH");
  }

  private static final class Plaintext extends ByteArrayOutputStream {
    Plaintext() { super(LIMIT); }
    DataInputStream input() { return new DataInputStream(new ByteArrayInputStream(buf, 0, count)); }
    void clear() { Arrays.fill(buf, (byte) 0); }
  }
}
