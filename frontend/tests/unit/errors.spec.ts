import { describe, expect, it } from 'vitest';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';

describe('具体校验错误与通用错误的区别', () => {
  it('保留服务端具体中文校验原因，不再用格式错误覆盖', () => {
    const reason = '文件名最多160字符，不能包含路径、控制符或特殊路径字符。';
    expect(describeError(new ApiError(400, 'INVALID_REQUEST', reason))).toBe(reason);
  });
  it('路径和展开大小失败给出不同的可操作原因', () => {
    const path = describeError(new ApiError(400, 'INVALID_REQUEST', 'Paths must be relative ASCII paths without empty, dot or parent segments'));
    const size = describeError(new ApiError(400, 'INVALID_REQUEST', 'Expanded archive exceeds 50 MiB'));
    expect(path).toContain('中文'); expect(path).toContain('文件夹');
    expect(size).toContain('解压'); expect(size).toContain('50 MiB');
    expect(path).not.toBe(size);
  });
  it('真正的请求解析错误和内部错误仍使用通用提示', () => {
    expect(describeError(new ApiError(400, 'INVALID_REQUEST', 'Malformed request or unsupported field'))).toContain('请求格式');
    expect(describeError(new ApiError(500, 'INTERNAL_ERROR', 'private stack trace fixture'))).not.toContain('private stack');
  });
});
