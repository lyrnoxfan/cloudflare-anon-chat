// 从 RTCPeerConnection.getStats() 里找出实际选中的候选对，并给出人类可读的链路说明。
// 纯函数，不依赖浏览器，便于单元测试。
export function pickSelectedPair(reports) {
  const list = [...reports];
  const byId = new Map(list.map((r) => [r.id, r]));
  let pair = null;
  for (const report of list) {
    if (report.type === 'transport' && report.selectedCandidatePairId && byId.has(report.selectedCandidatePairId)) {
      pair = byId.get(report.selectedCandidatePairId);
      break;
    }
  }
  if (!pair) {
    const succeeded = list.filter((r) => r.type === 'candidate-pair' && r.state === 'succeeded');
    pair = succeeded.find((r) => r.selected || r.nominated) || (succeeded.length === 1 ? succeeded[0] : null);
  }
  if (!pair) return null;
  const local = byId.get(pair.localCandidateId);
  const remote = byId.get(pair.remoteCandidateId);
  return {
    localCandidateType: local?.candidateType || pair.localCandidateType || '',
    remoteCandidateType: remote?.candidateType || pair.remoteCandidateType || '',
  };
}

export function pathLabel(pair) {
  if (!pair) return '';
  const types = [pair.localCandidateType, pair.remoteCandidateType].filter(Boolean);
  if (types.length < 2) return types.length ? 'P2P 直连' : '';
  if (types.includes('relay')) return '服务器中继';
  if (types.every((type) => type === 'host')) return 'P2P 直连 · 同一局域网';
  if (types.some((type) => type === 'srflx' || type === 'prflx')) return 'P2P 直连 · NAT 穿透';
  return 'P2P 直连';
}
