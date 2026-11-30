import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { publishCandidate, COMMIT, TAG } from './publish-schema-v1-rc1.mjs';
const notes = 'Candidate notes\n';
const assets = ['a.zip', 'b.tar'].map(name => { const bytes = Buffer.from(name); return {
  name, bytes, sha256: crypto.createHash('sha256').update(bytes).digest('hex'),
}; });
const remote = a => ({ name: a.name, size: a.bytes.length, digest: `sha256:${a.sha256}`, state: 'uploaded' });
function fixture(overrides = {}) {
  const state = { tag: null, release: null, assets: [], calls: [], ...overrides };
  const api = async (method, endpoint, payload) => {
    state.calls.push({ method, endpoint, payload });
    if (method === 'GET' && endpoint.startsWith('/git/ref/')) return state.tag;
    if (method === 'GET' && endpoint === '/releases?per_page=100') return state.release ? [state.release] : [];
    if (method === 'GET' && endpoint.endsWith('/assets?per_page=100')) return structuredClone(state.assets);
    if (method === 'GET' && endpoint === '/releases/42') return state.release;
    if (method === 'POST' && endpoint === '/git/refs') { state.tag = { object: { type: 'commit', sha: payload.sha } }; return state.tag; }
    if (method === 'POST' && endpoint === '/releases') { state.release = { id: 42, ...payload }; return state.release; }
    if (method === 'UPLOAD') {
      if (state.failUpload) throw Error('Upload interrupted');
      const result = remote(payload); state.assets.push(result); return result;
    }
    if (method === 'PATCH' && endpoint === '/releases/42') { Object.assign(state.release, payload); return state.release; }
    throw Error('Unexpected call '+method+' '+endpoint);
  };
  return { state, api };
}
const initial = () => ({ id: 42, tag_name: TAG, target_commitish: COMMIT, name: 'SOTA OS schema-v1-rc.1',
  body: notes, prerelease: true, draft: true });
const tag = () => ({ object: { type: 'commit', sha: COMMIT } });
const writes = state => state.calls.filter(c => c.method !== 'GET');

test('creates pinned tag and draft, verifies every upload, then publishes only as prerelease', async () => {
  const {state,api}=fixture(); const r=await publishCandidate(api,assets,notes);
  assert.equal(r.draft,false);assert.equal(r.prerelease,true);assert.equal(r.make_latest,'false');
  const mutations=writes(state);assert.deepEqual(mutations.map(c=>c.method),['POST','POST','UPLOAD','UPLOAD','PATCH']);
  assert.equal(mutations[0].payload.sha,COMMIT);assert.equal(mutations[1].payload.draft,true);
  assert.equal(state.calls.at(-1).endpoint,`/git/ref/tags/${TAG}`);
});
test('resumes matching draft without duplicating tag or already verified asset', async () => {
  const {state,api}=fixture({tag:tag(),release:initial(),assets:[remote(assets[0])]});
  await publishCandidate(api,assets,notes);
  assert.deepEqual(writes(state).map(c=>c.method),['UPLOAD','PATCH']);
  assert.equal(writes(state)[0].payload.name,'b.tar');
});
test('a complete matching published prerelease is a read-only successful retry', async () => {
  const {state,api}=fixture({tag:tag(),release:{...initial(),draft:false},assets:assets.map(remote)});
  await publishCandidate(api,assets,notes);assert.equal(writes(state).length,0);
});
test('wrong existing tag fails before any mutation', async () => {
  const {state,api}=fixture({tag:{object:{type:'commit',sha:'0'.repeat(40)}}});
  await assert.rejects(publishCandidate(api,assets,notes),/another commit/);assert.equal(writes(state).length,0);
});
test('different release notes, target or stable status cannot be overwritten', async () => {
  for(const change of [{body:'other'}, {target_commitish:'main'}, {prerelease:false}]) {
    const {state,api}=fixture({tag:tag(),release:{...initial(),...change}});
    await assert.rejects(publishCandidate(api,assets,notes));assert.equal(writes(state).length,0);
  }
});
test('changed, incomplete, duplicate or extra existing assets refuse publication without deletion', async () => {
  for(const existing of [[{...remote(assets[0]),digest:'sha256:bad'}], [{...remote(assets[0]),state:'starter'}],
    [remote(assets[0]),remote(assets[0])], [{...remote(assets[0]),name:'unexpected'}]]) {
    const {state,api}=fixture({tag:tag(),release:initial(),assets:existing});
    await assert.rejects(publishCandidate(api,assets,notes));assert.equal(writes(state).length,0);
  }
});
test('interrupted upload leaves a draft and never publishes or deletes', async () => {
  const {state,api}=fixture({failUpload:true});
  await assert.rejects(publishCandidate(api,assets,notes),/Upload interrupted/);
  assert.equal(state.release.draft,true);assert.ok(!writes(state).some(c=>['PATCH','DELETE'].includes(c.method)));
});
test('missing assets on a published release are not silently repaired', async () => {
  const {state,api}=fixture({tag:tag(),release:{...initial(),draft:false},assets:[remote(assets[0])]});
  await assert.rejects(publishCandidate(api,assets,notes),/lacks expected assets/);assert.equal(writes(state).length,0);
});
test('invalid local asset inventory fails before any network request', async () => {
  for(const invalid of [[],[assets[0],assets[0]],[{...assets[0],sha256:'bad'}]]) {
    const {state,api}=fixture();await assert.rejects(publishCandidate(api,invalid,notes));assert.equal(state.calls.length,0);
  }
});
