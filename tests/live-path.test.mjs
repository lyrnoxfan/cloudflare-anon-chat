import {test} from 'node:test';
import assert from 'node:assert/strict';
import {pickSelectedPair, pathLabel} from '../public/live-path.js';

const candidate = (id, type) => ({id, type: 'local-candidate', candidateType: type});
const pair = (id, local, remote, extra = {}) => ({id, type: 'candidate-pair', state: 'succeeded', localCandidateId: local, remoteCandidateId: remote, ...extra});

test('transport.selectedCandidatePairId wins over other succeeded pairs', () => {
  const reports = [
    {id: 'T', type: 'transport', selectedCandidatePairId: 'p2'},
    pair('p1', 'l1', 'r1'),
    pair('p2', 'l2', 'r2'),
    candidate('l1', 'relay'),
    candidate('r1', 'relay'),
    candidate('l2', 'host'),
    candidate('r2', 'host'),
  ];
  assert.deepEqual(pickSelectedPair(reports), {localCandidateType: 'host', remoteCandidateType: 'host'});
  assert.equal(pathLabel(pickSelectedPair(reports)), 'P2P 直连 · 同一局域网');
});

test('falls back to a succeeded nominated pair when no transport report exists', () => {
  const reports = [
    pair('p1', 'l1', 'r1', {nominated: true}),
    candidate('l1', 'srflx'),
    candidate('r1', 'host'),
  ];
  assert.equal(pathLabel(pickSelectedPair(reports)), 'P2P 直连 · NAT 穿透');
});

test('relay on either side is reported as server relay', () => {
  const reports = [pair('p', 'l', 'r'), candidate('l', 'host'), candidate('r', 'relay')];
  assert.equal(pathLabel(pickSelectedPair(reports)), '服务器中继');
});

test('unknown or incomplete stats never claim a direct path', () => {
  assert.equal(pickSelectedPair([]), null);
  assert.equal(pathLabel(null), '');
  assert.equal(pathLabel({localCandidateType: '', remoteCandidateType: ''}), '');
  assert.equal(pathLabel({localCandidateType: 'host', remoteCandidateType: ''}), 'P2P 直连');
});

test('candidate types embedded on the pair are used when candidate reports are absent', () => {
  const reports = [{id: 'p', type: 'candidate-pair', state: 'succeeded', selected: true, localCandidateType: 'prflx', remoteCandidateType: 'srflx'}];
  assert.equal(pathLabel(pickSelectedPair(reports)), 'P2P 直连 · NAT 穿透');
});
