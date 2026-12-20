// 房间消息搜索的纯函数。这里不依赖 Worker 运行时，便于被 node:test 直接导入做单元测试。
export const SEARCH_MAX_QUERY = 80;
export const SEARCH_RESULTS = 50;

// 与 messages.kind 的取值一致；服务端用它做白名单，避免把任意字符串拼进查询。
export const SEARCH_KINDS = ['text', 'image', 'video', 'audio', 'file'] as const;
export type SearchKind = typeof SEARCH_KINDS[number];

export function isSearchKind(value: unknown): value is SearchKind {
  return typeof value === 'string' && (SEARCH_KINDS as readonly string[]).includes(value);
}

// LIKE 模式里的通配符必须转义，否则用户输入 "%" 或 "_" 会匹配整间房的历史。
export function escapeLike(query: string): string {
  return query.replace(/[\\%_]/g, (ch) => `\\${ch}`);
}

export function searchPattern(query: string): string {
  return `%${escapeLike(query)}%`;
}

const isLowSurrogate = (code: number) => code >= 0xdc00 && code <= 0xdfff;

function clip(source: string, max: number): string {
  if (source.length <= max) return source;
  let end = max;
  if (isLowSurrogate(source.charCodeAt(end))) end--;
  return `${source.slice(0, end)}…`;
}

// 搜索结果只返回命中位置附近的一段文本，避免 50 条 4000 字消息把响应撑爆。
export function snippet(source: string, query: string, radius = 36): string {
  const text = source || '';
  const needle = query.toLowerCase();
  if (!needle) return clip(text, radius * 2);
  const at = text.toLowerCase().indexOf(needle);
  if (at < 0) return clip(text, radius * 2);
  let start = Math.max(0, at - radius);
  let end = Math.min(text.length, at + needle.length + radius);
  // 不要从代理对中间切断表情。
  if (start > 0 && isLowSurrogate(text.charCodeAt(start))) start--;
  if (end < text.length && isLowSurrogate(text.charCodeAt(end))) end++;
  return `${start > 0 ? '…' : ''}${text.slice(start, end)}${end < text.length ? '…' : ''}`;
}
