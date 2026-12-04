// Creates identities exclusively for a single debug test run on an emulator.
import { generateKeyPairSync, createHash } from 'node:crypto';
import { spawnSync } from 'node:child_process';
import { writeFile, rename } from 'node:fs/promises';
import { join } from 'node:path';
import { createBrokerServer } from './server.mjs';

const [metadataPath, serial, runId] = process.argv.slice(2);
if (!metadataPath || !/^emulator-\d+$/.test(serial) || !/^[a-f0-9]{32}$/.test(runId)) {
  throw new Error('Expected a metadata path, emulator serial and fixture ID from Verify.ps1.');
}

const keys = new Map();
const identities = {};
for (const role of ['source', 'admin']) {
  const { publicKey, privateKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const spki = publicKey.export({ type: 'spki', format: 'der' });
  keys.set(createHash('sha256').update(spki).digest('hex'), publicKey);
  identities[role] = {
    public: spki.toString('base64'),
    private: privateKey.export({ type: 'pkcs8', format: 'der' }).toString('base64'),
  };
}

// Feed the test process through its private cache. Keep keys off the command line and out of APKs.
const adb = join(process.env.ANDROID_HOME, 'platform-tools', 'adb.exe');
const command = `run-as br.com.lembrei.familia sh -c 'umask 077 && mkdir -p cache && cat > cache/broker-${runId}.json'`;
const installed = spawnSync(adb, ['-s', serial, 'shell', '-T', command], {
  input: JSON.stringify(identities), stdio: ['pipe', 'ignore', 'ignore'], timeout: 10000,
});
if (installed.status !== 0) throw new Error('Could not provision debug test identities.');

const server = createBrokerServer(keys);
server.listen(0, '127.0.0.1', async () => {
  const info = JSON.stringify({ port: server.address().port, pid: process.pid });
  await writeFile(metadataPath + '.tmp', info);
  await rename(metadataPath + '.tmp', metadataPath);
});
process.on('SIGTERM', () => server.close(() => process.exit(0)));
