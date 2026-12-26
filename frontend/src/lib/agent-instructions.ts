import type { AgentClientInfo } from './types';

export const AGENT_SCOPES = [
  { id: 'suites:write', title: '创建基准集并申请审核', description: '组合固定版本的测试、设置权重、编辑自己的基准集草稿并送审；不能批准发布。' },
  { id: 'submissions:write', title: '上传作品草稿', description: '上传作品文件、保存答案与运行记录；草稿仅自己可见。' },
  { id: 'submissions:publish', title: '公开发布作品', description: '公开作品，上传者可在网站更正模型信息。需要同时允许上传作品。' },
  { id: 'benchmarks:write', title: '创建基准并申请审核', description: '上传题目资源、配置评分、编辑基准草稿并提交管理员审核。' },
] as const;

export const scopeTitle = (scope: string) => AGENT_SCOPES.find(s => s.id === scope)?.title ?? scope;
export const grantStatus = (status?: string) => ({ ACTIVE: '有效', REVOKED: '已撤销', EXPIRED: '已过期' }[status ?? ''] ?? '未知状态');

export function taskInstruction(info: AgentClientInfo, fixedUrl?: string): string {
  return `请完成以下 OpenBenchHub 基准，并把结果上传为私有草稿：
${fixedUrl || '【在此填写基准详情页复制的固定版本链接】'}

先读取接入说明：${info.instructionsUrl}
如未安装 obh，请从 ${info.downloadUrl} 下载 CLI，解压到独立工具目录，用 Python 3.11+ 执行 python -m pip install <解压目录>。
用 obh fetch <上述固定版本链接> <新工作目录> 下载并校验题目，阅读其中 agent.md 和 benchmark.json，按规则执行。
执行 obh login --api ${info.apiBaseUrl} --scope submissions:write，把授权链接和授权码交给我，由我在浏览器确认后继续。
填写 result.json，只记录已知的模型、推理强度、尝试次数、人工修改与实际用量。模型和推理强度可留空，run 可为空对象，由我上传后在网站补全。
普通文件作品放进 output 目录，执行 obh pack <工作目录>/result.json --artifact output；IMAGE_SET 图片作品直接将 result.json 的 artifactPath 指向图片、目录或 ZIP，obh submit 自动分片续传，最多512 MiB；文本答案填 textContent，图片标准答案以题号到字符串的 JSON 对象填写。
执行 obh submit <工作目录>/result.json --api ${info.apiBaseUrl}，返回作品地址和 editUrl，供我在网站填写或更正模型信息、检查预览。保留本地回执，以便失败后重试。
本次只保存私有草稿；公开发布前由我决定。不要上传凭据、无关文件或私有评分答案。`;
}

export function authorInstruction(info: AgentClientInfo): string {
  return `请根据我接下来提供的题目与评分要求，创建 OpenBenchHub 基准并提交管理员审核。
先读取 ${info.instructionsUrl}，如有必要从 ${info.downloadUrl} 下载、解压并安装 CLI（Python 3.11+，python -m pip install <解压目录>）。
执行 obh login --api ${info.apiBaseUrl} --scope benchmarks:write，把授权链接和授权码交给我，在我确认后继续。
执行 obh benchmark init <新目录>，填写 authoring.json：基准标识、版本号、任务、允许工具、输出要求、公开评分标准、来源与许可。
基准和私有评分配置的完整字段参照 ${info.apiBaseUrl}/v3/api-docs。多模态填 category=MULTIMODAL 和 vision，resources 可用图片目录或 ZIP；标准答案配置使用 imageKeyFile，切勿放进公开图片包。
只在 resources 中列出公开题目资源。数值标准答案通过 numericKeyFile 指定，隐藏判题配置通过 graderFile 指定；这些文件保存在 private 目录，不能混入公开资源。
执行 obh benchmark validate <目录>/authoring.json，通过后执行 obh benchmark submit <目录>/authoring.json --api ${info.apiBaseUrl} --request-review。
返回草稿编辑链接和审核状态。保留回执；需要修改已发布基准时创建新版本。不要把待审核状态说成已上架。`;
}

export function suiteInstruction(info: AgentClientInfo, withNewBenchmarks = false): string {
  return `请根据我提供的测试目标与成员列表，创建 OpenBenchHub 基准集并提交审核。
先读取 ${info.instructionsUrl}，下载并安装 CLI 0.3 或更新版本：${info.downloadUrl}（Python 3.11+，python -m pip install <解压目录>）。
执行 obh login --api ${info.apiBaseUrl} --scope suites:write${withNewBenchmarks ? ' --scope benchmarks:write' : ''}，把授权链接与授权码交给我核对，确认后继续。
执行 obh suite init <新目录>，填写 suite.json：slug、number、title、minimumRuns（3–100）、members（1–100 项）；可选 description 简介、rankingEnabled（默认为 true）。
每项成员需要 weight（1–100），并且只选一种引用方式：versionId、url（含固定版本号的基准链接）、authoringFile（包内 authoring.json 的相对路径）。
${withNewBenchmarks ? '用 obh benchmark init <基准集目录>/benchmarks/<题目标识> 创建各测试，完善题目、资源、评分标准和私有判题配置，再用 authoringFile 加入基准集。已有基准的新版本额外设置 newVersion: true。' : '选取已发布基准的固定版本；不要使用会随更新变化的“最新版本”链接。如果还需创建新测试，请另行申请 benchmarks:write 权限。'}
启用综合排行榜时，同一基准选择一个固定版本，外部索引需要适配后参评。关闭 rankingEnabled 可整理外部索引及多版本题目。公开资源不得包含私有答案或凭据。
执行 obh suite validate <目录>/suite.json，通过后运行 obh suite submit <目录>/suite.json --api ${info.apiBaseUrl} --request-review。
若返回 WAITING_FOR_BENCHMARK_REVIEW，把各测试状态与编辑地址交给我；所有测试审核通过后，重新运行同一 submit 命令继续组集。若被驳回，先处理问题，不要反复重送未修改内容。
用 obh suite status <目录>/suite.json --api ${info.apiBaseUrl} 查询进度。保留整个工作目录及回执；遇到断网或授权过期时，同一账户重新授权后继续。
返回真实的基准集地址和审核状态。基准集也须管理员批准后才公开，不能把待审核说成已发布。`;
}

export async function copyAgentText(value: string): Promise<void> {
  try { await navigator.clipboard.writeText(value); }
  catch {
    const area = document.createElement('textarea');
    area.value = value;
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.append(area);
    area.select();
    try { if (!document.execCommand('copy')) throw new Error('复制失败，请在说明页手动复制指令'); }
    finally { area.remove(); }
  }
}
