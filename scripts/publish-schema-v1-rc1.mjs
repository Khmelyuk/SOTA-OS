import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { verifyEvidence } from './verify-release-evidence.mjs';

export const REPO = 'Khmelyuk/SOTA-OS';
export const TAG = 'schema-v1-rc.1';
export const COMMIT = 'c8c286bea1bdee72149ca7ee44a4e2b89b480d2b';
const DESCRIPTOR_SHA = '63aa95e1e6af940e2ee42c366907bf1ff919cf7d869d192ea8da416bbeea7a60';
const hash = bytes => crypto.createHash('sha256').update(bytes).digest('hex');
const json = file => JSON.parse(fs.readFileSync(file, 'utf8'));
const title = 'SOTA OS schema-v1-rc.1';

export function checkAsset(actual, expected) {
  assert.equal(actual.name, expected.name, 'Asset name mismatch');
  assert.equal(actual.state, 'uploaded', 'Incomplete asset upload');
  assert.equal(actual.size, expected.bytes.length, 'Asset size mismatch');
  assert.equal(actual.digest, `sha256:${expected.sha256}`, 'Asset digest mismatch');
}

/** No deletion, force update, overwrite or implicit upgrade from prerelease to stable. */
export async function publishCandidate(api, assets, notes) {
  assert.ok(assets.length > 0 && new Set(assets.map(a => a.name)).size === assets.length);
  for (const asset of assets) assert.equal(hash(asset.bytes), asset.sha256, 'Local asset digest mismatch');
  const tagPath = `/git/ref/tags/${TAG}`;
  const checkTag = ref => {
    assert.equal(ref?.object?.type, 'commit', 'Expected lightweight candidate tag');
    assert.equal(ref.object.sha, COMMIT, 'Candidate tag points to another commit');
  };
  const tag = await api('GET', tagPath, null, true);
  if (tag) checkTag(tag);
  const releases = await api('GET', '/releases?per_page=100');
  assert.ok(releases.length < 100, 'Release listing needs pagination; refusing incomplete inventory');
  const matches = releases.filter(r => r.tag_name === TAG);
  assert.ok(matches.length <= 1, 'Duplicate candidate releases');
  let release = matches[0];
  if (release) {
    assert.equal(release.target_commitish, COMMIT, 'Release target mismatch');
    assert.equal(release.name, title, 'Release name mismatch');
    assert.equal(release.body, notes, 'Release notes mismatch');
    assert.equal(release.prerelease, true, 'Existing release is not a prerelease');
    if (!release.draft) checkTag(tag);
  }
  // All existing assets must match before any missing upload or publication is attempted.
  const existing = release ? await api('GET', `/releases/${release.id}/assets?per_page=100`) : [];
  assert.ok(existing.length < 100 && new Set(existing.map(a => a.name)).size === existing.length);
  for (const asset of existing) {
    const expected = assets.find(a => a.name === asset.name);
    assert.ok(expected, 'Unexpected existing release asset');
    checkAsset(asset, expected);
  }
  if (release && !release.draft) {
    assert.equal(existing.length, assets.length, 'Published release lacks expected assets');
    return release;
  }
  if (!tag) await api('POST', '/git/refs', { ref: `refs/tags/${TAG}`, sha: COMMIT });
  checkTag(await api('GET', tagPath));
  release ??= await api('POST', '/releases', {
    tag_name: TAG, target_commitish: COMMIT, name: title, body: notes,
    draft: true, prerelease: true, make_latest: 'false', generate_release_notes: false,
  });
  for (const asset of assets) {
    if (existing.some(a => a.name === asset.name)) continue;
    const uploaded = await api('UPLOAD', `/releases/${release.id}/assets?name=${encodeURIComponent(asset.name)}`, asset);
    checkAsset(uploaded, asset);
  }
  const uploaded = await api('GET', `/releases/${release.id}/assets?per_page=100`);
  assert.equal(uploaded.length, assets.length, 'Incomplete release inventory');
  assert.equal(new Set(uploaded.map(a => a.name)).size, assets.length);
  for (const asset of assets) checkAsset(uploaded.find(a => a.name === asset.name), asset);
  checkTag(await api('GET', tagPath));
  await api('PATCH', `/releases/${release.id}`, { draft: false, prerelease: true, make_latest: 'false' });
  const published = await api('GET', `/releases/${release.id}`);
  assert.equal(published.draft, false); assert.equal(published.prerelease, true);
  assert.equal(published.tag_name, TAG);
  checkTag(await api('GET', tagPath));
  return published;
}

function client(token) {
  return async (method, endpoint, payload, optional = false) => {
    const upload = method === 'UPLOAD';
    const response = await fetch(`https://${upload ? 'uploads' : 'api'}.github.com/repos/${REPO}${endpoint}`, {
      method: upload ? 'POST' : method,
      headers: { Authorization: `Bearer ${token}`, Accept: 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28', ...(payload ? { 'Content-Type': upload ? 'application/octet-stream' : 'application/json' } : {}) },
      body: payload ? (upload ? payload.bytes : JSON.stringify(payload)) : undefined,
      signal: AbortSignal.timeout(120000),
    });
    if (optional && response.status === 404) return null;
    assert.ok(response.ok, `GitHub ${method} ${endpoint}: HTTP ${response.status}`);
    return response.json();
  };
}

export function prepareAssets(archive, root = process.cwd()) {
  const descriptorFile = path.join(root, `docs/releases/${TAG}.json`);
  const descriptorBytes = fs.readFileSync(descriptorFile);
  assert.equal(hash(descriptorBytes), DESCRIPTOR_SHA, 'Original candidate descriptor changed');
  const c = JSON.parse(descriptorBytes);
  const backup = json(path.join(root, `docs/releases/${TAG}-backup.json`));
  assert.equal(backup.candidateDescriptorSha256, DESCRIPTOR_SHA);
  assert.equal(backup.status, 'verified'); assert.equal(backup.identicalFiles, 581);
  assert.equal(backup.fileBytes, 74681264);
  const result = verifyEvidence(path.join(archive, 'evidence'), {
    commit: COMMIT, ci: { repository: REPO, runId: c.ci.runId, attempt: c.ci.attempt },
    manifestSha256: c.ci.manifestSha256, provenanceRoot: path.join(archive, 'source'),
  });
  assert.equal(result.source.tree, c.source.tree);
  assert.deepEqual(result.totals, c.acceptance.ordinaryJUnit);
  assert.equal(result.provenanceFilesVerified, c.acceptance.provenanceFilesVerified);
  const assets = [];
  const add = (name, file, expected) => {
    const bytes = fs.readFileSync(file), sha256 = hash(bytes);
    if (expected) { assert.equal(bytes.length, expected.bytes); assert.equal(sha256, expected.sha256); }
    assets.push({ name, bytes, sha256 });
  };
  add('evidence.zip', path.join(archive, 'evidence.zip'), c.ci.artifact);
  add('source.tar', path.join(archive, 'source.tar'), c.sourceArchive);
  for (const distribution of c.distributions)
    add(path.basename(distribution.path), path.join(archive, 'evidence', distribution.path), distribution);
  add('candidate.json', descriptorFile);
  add('backup-verification.json', path.join(root, `docs/releases/${TAG}-backup.json`));
  add('release-notes.md', path.join(root, `docs/releases/${TAG}-notes.md`));
  const bytes = Buffer.from(assets.map(a => `${a.sha256}  ${a.name}`).join('\n') + '\n');
  assets.push({ name: 'SHA256SUMS', bytes, sha256: hash(bytes) });
  return { candidate: c, assets, notes: assets.find(a => a.name === 'release-notes.md').bytes.toString('utf8') };
}

async function main() {
  assert.equal(process.env.GITHUB_REPOSITORY, REPO);
  assert.equal(process.env.GITHUB_REF, 'refs/heads/main');
  assert.ok(['push', 'workflow_dispatch'].includes(process.env.GITHUB_EVENT_NAME));
  const token = process.env.GITHUB_TOKEN; assert.ok(token, 'GITHUB_TOKEN required');
  const api = client(token), root = process.cwd();
  const descriptor = fs.readFileSync(`docs/releases/${TAG}.json`);
  assert.equal(hash(descriptor), DESCRIPTOR_SHA);
  const c = JSON.parse(descriptor);
  const run = await api('GET', `/actions/runs/${c.ci.runId}`);
  assert.equal(run.status, 'completed'); assert.equal(run.conclusion, 'success');
  assert.equal(run.head_sha, COMMIT); assert.equal(String(run.run_attempt), c.ci.attempt);
  const artifact = await api('GET', `/actions/artifacts/${c.ci.artifact.id}`);
  assert.equal(artifact.workflow_run.head_sha, COMMIT); assert.equal(artifact.expired, false);
  assert.equal(artifact.digest, `sha256:${c.ci.artifact.sha256}`);
  assert.equal(artifact.size_in_bytes, c.ci.artifact.bytes);
  fs.mkdirSync('build', { recursive: true });
  const archive = fs.mkdtempSync(path.join(root, 'build/publish-rc1-'));
  const response = await fetch(`https://api.github.com/repos/${REPO}/actions/artifacts/${artifact.id}/zip`, {
    headers: { Authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(120000),
  });
  assert.ok(response.ok, `Artifact download: HTTP ${response.status}`);
  const chunks = []; let size = 0;
  for await (const chunk of response.body) { size += chunk.length; assert.ok(size <= artifact.size_in_bytes); chunks.push(chunk); }
  const zip = Buffer.concat(chunks);
  assert.equal(zip.length, c.ci.artifact.bytes); assert.equal(hash(zip), c.ci.artifact.sha256);
  fs.writeFileSync(path.join(archive, 'evidence.zip'), zip, { flag: 'wx' });
  const exec = (command, args) => execFileSync(command, args, { timeout: 60000, stdio: 'pipe' });
  exec('unzip', ['-q', path.join(archive, 'evidence.zip'), '-d', path.join(archive, 'evidence')]);
  exec('git', ['archive', '--format=tar', '--prefix=source/', COMMIT, `--output=${archive}/source.tar`]);
  assert.equal(hash(fs.readFileSync(path.join(archive, 'source.tar'))), c.sourceArchive.sha256);
  exec('tar', ['-xf', path.join(archive, 'source.tar'), '-C', archive]);
  const prepared = prepareAssets(archive, root);
  console.log(`Verified candidate ${COMMIT}; ${prepared.assets.length} assets; original CI ${c.ci.runId}.`);
  const release = await publishCandidate(api, prepared.assets, prepared.notes);
  console.log(`Published prerelease: ${release.html_url}`);
  fs.writeFileSync('build/rc1-publication.json', JSON.stringify(release, null, 2) + '\n');
}
if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) await main();
