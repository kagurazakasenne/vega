import { useCallback, useEffect, useState } from 'react';
import {
  AlertCircle,
  Cpu,
  Gauge,
  HardDrive,
  Info,
  RefreshCw,
  Save,
  SlidersHorizontal,
  Zap,
} from 'lucide-react';
import { api, ApiError } from '../../api';
import { useToast } from '../../context/ToastContext';
import type { CacheStatus, GPUInfo } from '../../types';
import { formatBytes, percentText } from '../../lib/format';
import { EmptyState, ProgressBar, Spinner } from '../../components/Progress';

const MIN_HOT = 64;
const MAX_HOT = 65536;
const MIN_TR = 512;
const MAX_TR = 262144;

const PLAY_POLICIES = [
  {
    key: 'auto',
    label: '智能判断',
    pill: '推荐',
    desc: '按浏览器能力自动决定：能直连就直连；只差封装就无损转封装；其余才转码（默认最高 1080p）。',
  },
  {
    key: 'direct',
    label: '直接播放（直连）',
    pill: '原画质',
    desc: '原文件直接发送，不转码、不转封装，画质无损、秒开；HEVC / MKV 等浏览器不支持的格式可能无法播放。',
  },
  {
    key: 'remux',
    label: '仅转封装',
    pill: '不重编码',
    desc: '只把容器换成 MP4，画面不重新编码，通常很快；H.264 的 MKV / TS 最适合。有声书仍按智能判断。',
  },
  {
    key: 'transcode',
    label: '强制转码',
    pill: '最兼容',
    desc: '所有视频都转成 H.264 / AAC，并按下面选择的分辨率输出；兼容性最好，首次播放需要等待转码。',
  },
];

const TRANSCODE_HEIGHTS = [
  { key: 'auto', label: '智能' },
  { key: '1080', label: '1080p' },
  { key: '720', label: '720p' },
  { key: '480', label: '480p' },
  { key: '360', label: '360p' },
  { key: 'source', label: '原分辨率' },
];

function policyLabel(key: string): string {
  return PLAY_POLICIES.find((p) => p.key === key)?.label ?? '智能判断';
}

function heightLabel(key: string): string {
  if (key === 'auto') return '智能（最高 1080p）';
  if (key === 'source') return '原分辨率';
  return `${key}p`;
}

function gpuOptionId(g: GPUInfo): string {
  return g.id;
}

export default function PlaybackSettings() {
  const { toast } = useToast();
  const [status, setStatus] = useState<CacheStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [saving, setSaving] = useState(false);

  const [hotEnabled, setHotEnabled] = useState(true);
  const [hotMB, setHotMB] = useState('');
  const [trMB, setTrMB] = useState('');
  const [hwChoice, setHwChoice] = useState('auto');
  const [playPolicy, setPlayPolicy] = useState('auto');
  const [trHeight, setTrHeight] = useState('auto');
  const [dirty, setDirty] = useState(false);

  const apply = useCallback((st: CacheStatus) => {
    setStatus(st);
    setHotEnabled(st.hot_enabled);
    setHotMB(String(Math.round(st.hot_limit_bytes / 1048576)));
    setTrMB(String(Math.round(st.transcode_limit_bytes / 1048576)));
    setHwChoice(st.hw_choice || 'auto');
    setPlayPolicy(st.play_policy || 'auto');
    setTrHeight(st.transcode_height || 'auto');
    setDirty(false);
  }, []);

  const load = useCallback(
    async (silent = false) => {
      if (!silent) setLoading(true);
      try {
        const st = await api<CacheStatus>('/cache/status');
        apply(st);
        setError('');
      } catch (e) {
        if (!silent) setError(e instanceof ApiError ? e.message : '无法读取缓存设置');
      } finally {
        if (!silent) setLoading(false);
      }
    },
    [apply],
  );

  useEffect(() => {
    void load();
  }, [load]);

  const mark = <T,>(setter: (v: T) => void) => (v: T) => {
    setter(v);
    setDirty(true);
  };

  const save = async () => {
    if (saving) return;
    const hot = Number(hotMB);
    const tr = Number(trMB);
    if (!Number.isFinite(hot) || hot < MIN_HOT || hot > MAX_HOT) {
      toast(`热缓存容量需在 ${MIN_HOT} MB 到 ${MAX_HOT} MB 之间`, 'error');
      return;
    }
    if (!Number.isFinite(tr) || tr < MIN_TR || tr > MAX_TR) {
      toast(`转码缓存容量需在 ${MIN_TR} MB 到 ${MAX_TR} MB 之间`, 'error');
      return;
    }
    setSaving(true);
    try {
      const st = await api<CacheStatus>('/settings/cache', {
        method: 'PUT',
        body: {
          hot_enabled: hotEnabled,
          hot_limit_mb: Math.round(hot),
          transcode_limit_mb: Math.round(tr),
          hw_accel: hwChoice !== 'off',
          hw_device: hwChoice,
          play_policy: playPolicy,
          transcode_height: trHeight,
        },
      });
      apply(st);
      toast('播放与缓存设置已保存', 'success');
    } catch (e) {
      toast(e instanceof ApiError ? e.message : '保存失败', 'error');
    } finally {
      setSaving(false);
    }
  };

  if (loading && !status) {
    return (
      <div className="page-loading">
        <Spinner size={20} /> 正在读取播放与缓存设置…
      </div>
    );
  }

  if (error && !status) {
    return (
      <EmptyState
        icon={<AlertCircle size={26} />}
        title="无法读取设置"
        desc={error}
        action={
          <button className="btn btn-primary" onClick={() => void load()}>
            <RefreshCw size={16} /> 重试
          </button>
        }
      />
    );
  }

  if (!status) return null;

  const activeGpu = status.gpus.find((g) => g.id === status.hw_device);
  const hotLimit = Math.max(1, Number(hotMB) || 0) * 1048576;
  const trLimit = Math.max(1, Number(trMB) || 0) * 1048576;

  return (
    <div className="set-stack">
      {/* Hardware acceleration */}
      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <Zap size={20} />
          </span>
          <div className="set-card-title">
            <h3>硬件加速（核显 / 独显）</h3>
            <p>只影响需要转码的视频（非 H.264/AAC 格式）。直连与转封装不占用显卡；转码失败会自动回退软件转码。</p>
          </div>
          <div className="set-card-status">
            {status.hw_accel && activeGpu ? (
              <span className="pill pill-ok">
                <CheckOk /> 正在使用：{activeGpu.kind_label} {activeGpu.name}
              </span>
            ) : (
              <span className="pill pill-muted">软件转码</span>
            )}
          </div>
        </header>

        <div className="gpu-options" role="radiogroup" aria-label="选择用于解码的显卡">
          <label className={`gpu-opt ${hwChoice === 'auto' ? 'is-active' : ''}`}>
            <input type="radio" name="hw" checked={hwChoice === 'auto'} onChange={() => mark(setHwChoice)('auto')} />
            <span className="gpu-radio" aria-hidden="true" />
            <span className="gpu-body">
              <span className="gpu-title">
                <strong>自动选择</strong>
                <span className="pill pill-accent">推荐</span>
              </span>
              <small>
                {status.hw_available
                  ? '自动使用第一块可用显卡；拔掉显卡或不可用时自动回退到软件转码。'
                  : '当前没有检测到可用显卡，将使用软件转码。'}
              </small>
            </span>
          </label>

          {status.gpus.map((g) => {
            const id = gpuOptionId(g);
            const active = hwChoice === id;
            return (
              <label key={id} className={`gpu-opt ${active ? 'is-active' : ''} ${!g.available ? 'is-disabled' : ''}`}>
                <input type="radio" name="hw" checked={active} disabled={!g.available} onChange={() => mark(setHwChoice)(id)} />
                <span className="gpu-radio" aria-hidden="true" />
                <span className="gpu-body">
                  <span className="gpu-title">
                    <strong>{g.name}</strong>
                    <span className={`pill ${g.kind === 'discrete' ? 'pill-gold' : g.kind === 'integrated' ? 'pill-accent' : 'pill-muted'}`}>
                      {g.kind_label}
                    </span>
                    {g.backend && <span className="pill pill-muted">{g.backend === 'nvenc' ? 'NVENC' : 'VAAPI'}</span>}
                    {!g.available && <span className="pill pill-danger">不可用</span>}
                  </span>
                  <small>
                    {g.node} · {g.vendor || '未知厂商'}
                    {!g.available && g.reason ? ` · ${g.reason}` : ''}
                  </small>
                </span>
              </label>
            );
          })}

          <label className={`gpu-opt ${hwChoice === 'off' ? 'is-active' : ''}`}>
            <input type="radio" name="hw" checked={hwChoice === 'off'} onChange={() => mark(setHwChoice)('off')} />
            <span className="gpu-radio" aria-hidden="true" />
            <span className="gpu-body">
              <span className="gpu-title">
                <strong>关闭</strong>
                <span className="pill pill-muted">仅软件转码</span>
              </span>
              <small>使用 CPU 转码（libx264），兼容性最好，但速度较慢、占用 CPU 较多。</small>
            </span>
          </label>
        </div>

        {status.gpus.length === 0 && (
          <div className="note-box note-quiet">
            <Info size={16} />
            <div>
              <p>
                未检测到显卡设备。核显与 AMD 独显需要把 <code>/dev/dri</code> 映射进容器（docker-compose 中取消 devices 注释）；NVIDIA 独显需要
                nvidia-container-toolkit，并且 FFmpeg 需包含 h264_nvenc 编码器。
              </p>
            </div>
          </div>
        )}
      </section>

      {/* Playback policy & transcode resolution */}
      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <SlidersHorizontal size={20} />
          </span>
          <div className="set-card-title">
            <h3>播放方式与转码分辨率</h3>
            <p>默认由系统智能判断（能直连就直连，只差封装就无损转封装，其余才转码）。也可以在这里固定播放方式与输出分辨率；播放页右下角还能临时切换。</p>
          </div>
          <div className="set-card-status">
            <span className="pill pill-accent">
              {policyLabel(playPolicy)}
              {playPolicy === 'transcode' ? ` · ${heightLabel(trHeight)}` : ''}
            </span>
          </div>
        </header>

        <div className="gpu-options" role="radiogroup" aria-label="播放方式">
          {PLAY_POLICIES.map((p) => {
            const active = playPolicy === p.key;
            return (
              <label key={p.key} className={`gpu-opt ${active ? 'is-active' : ''}`}>
                <input type="radio" name="play-policy" checked={active} onChange={() => mark(setPlayPolicy)(p.key)} />
                <span className="gpu-radio" aria-hidden="true" />
                <span className="gpu-body">
                  <span className="gpu-title">
                    <strong>{p.label}</strong>
                    <span className={`pill ${p.key === 'auto' ? 'pill-accent' : 'pill-muted'}`}>{p.pill}</span>
                  </span>
                  <small>{p.desc}</small>
                </span>
              </label>
            );
          })}
        </div>

        <div className="cache-block">
          <div className="cache-head">
            <div>
              <strong>转码分辨率</strong>
              <p>
                仅在「强制转码」时生效，当前为 <b>{heightLabel(trHeight)}</b>。
                {trHeight === 'source' ? ' 不缩放分辨率，4K 转码会明显更慢、更占 CPU / 显卡。' : ''}
              </p>
            </div>
          </div>
          <div className={`speed-picker ${playPolicy !== 'transcode' ? 'is-disabled' : ''}`} role="radiogroup" aria-label="转码分辨率">
            {TRANSCODE_HEIGHTS.map((h) => (
              <button
                key={h.key}
                type="button"
                role="radio"
                aria-checked={trHeight === h.key}
                disabled={playPolicy !== 'transcode'}
                className={trHeight === h.key ? 'is-active' : ''}
                onClick={() => mark(setTrHeight)(h.key)}
              >
                {h.label}
              </button>
            ))}
          </div>
          <small className="cache-hint">
            「智能」只在片源高于 1080p 时缩到 1080p；选择固定分辨率不会放大低于该分辨率的片源。直连与转封装始终不缩放。
          </small>
        </div>
      </section>

      {/* SSD caches */}
      <section className="card set-card">
        <header className="set-card-head">
          <span className="set-icon">
            <HardDrive size={20} />
          </span>
          <div className="set-card-title">
            <h3>固态缓存</h3>
            <p>所有缓存都在 <code>/data</code>（固态盘）内，不会写入机械盘；超出容量时按最近使用自动淘汰。</p>
          </div>
          <div className="set-card-status">
            <button type="button" className="btn btn-ghost btn-sm" onClick={() => void load(true)}>
              <RefreshCw size={14} /> 刷新用量
            </button>
          </div>
        </header>

        <div className="cache-block">
          <div className="cache-head">
            <div>
              <strong>音频热缓存</strong>
              <p>有声书与剧集音频首次播放时复制到固态盘，之后播放、拖动、切换章节都不再唤醒机械盘。</p>
            </div>
            <button
              type="button"
              role="switch"
              aria-checked={hotEnabled}
              aria-label="启用音频热缓存"
              className={`switch ${hotEnabled ? 'is-on' : ''}`}
              onClick={() => mark(setHotEnabled)(!hotEnabled)}
            >
              <span />
            </button>
          </div>
          <div className="cache-row">
            <label className="cache-field">
              <span>容量上限</span>
              <div className="input-unit">
                <input
                  type="number"
                  min={MIN_HOT}
                  max={MAX_HOT}
                  step={64}
                  value={hotMB}
                  disabled={!hotEnabled}
                  onChange={(e) => mark(setHotMB)(e.target.value)}
                />
                <em>MB</em>
              </div>
            </label>
            <div className="cache-usage">
              <div className="cache-usage-row">
                <span>
                  已用 {formatBytes(status.hot_used_bytes)} / {formatBytes(hotEnabled ? hotLimit : status.hot_limit_bytes)}
                </span>
                <small>{status.hot_files} 个文件</small>
              </div>
              <ProgressBar value={hotEnabled ? (status.hot_used_bytes / hotLimit) * 100 : 0} />
            </div>
          </div>
          <small className="cache-hint">范围 {MIN_HOT}–{MAX_HOT} MB。{hotEnabled ? '' : '当前已关闭，关闭时不会保留热缓存文件。'}</small>
        </div>

        <div className="cache-block">
          <div className="cache-head">
            <div>
              <strong>转码 / 转封装缓存</strong>
              <p>浏览器无法直接播放的格式会按需转换一次并缓存，下次打开同一文件直接秒开。</p>
            </div>
          </div>
          <div className="cache-row">
            <label className="cache-field">
              <span>容量上限</span>
              <div className="input-unit">
                <input
                  type="number"
                  min={MIN_TR}
                  max={MAX_TR}
                  step={512}
                  value={trMB}
                  onChange={(e) => mark(setTrMB)(e.target.value)}
                />
                <em>MB</em>
              </div>
            </label>
            <div className="cache-usage">
              <div className="cache-usage-row">
                <span>
                  已用 {formatBytes(status.transcode_used_bytes)} / {formatBytes(trLimit)}
                </span>
                <small>{status.transcode_files} 个文件</small>
              </div>
              <ProgressBar value={(status.transcode_used_bytes / trLimit) * 100} />
            </div>
          </div>
          <small className="cache-hint">范围 {MIN_TR}–{MAX_TR} MB。保存后超出新上限的部分会立即按 LRU 清理。</small>
        </div>

        {status.jobs.length > 0 && (
          <div className="job-list">
            <div className="job-title">
              <Cpu size={15} /> 正在处理的任务
            </div>
            {status.jobs.map((j) => (
              <div key={`${j.media_id}-${j.mode}-${j.height || ''}`} className="job-row">
                <span className="job-id">#{j.media_id}</span>
                <span className={`pill ${j.hw ? 'pill-gold' : 'pill-muted'}`}>
                  {j.hw
                    ? `硬件加速${j.mode === 'transcode' && j.height && j.height !== 'auto' ? ` · ${j.height === 'source' ? '原分辨率' : `${j.height}p`}` : ''}`
                    : j.mode === 'remux'
                      ? '转封装'
                      : j.mode === 'transcode' && j.height && j.height !== 'auto'
                        ? `转码 · ${j.height === 'source' ? '原分辨率' : `${j.height}p`}`
                        : '软件转码'}
                </span>
                <span className="job-state">
                  {j.status === 'queued' ? '排队中' : j.status === 'running' ? `处理中 ${percentText(j.progress)}` : j.status === 'ready' ? '已完成' : '失败'}
                </span>
                {j.status === 'running' && <span className="job-speed">{j.speed || ''}</span>}
                <div className="job-bar">
                  <ProgressBar value={j.progress} />
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      <div className="set-savebar">
        <span className="set-savebar-text">
          <Gauge size={15} />
          {dirty ? '有未保存的修改' : '设置已保存'}
        </span>
        <button type="button" className="btn btn-primary" onClick={() => void save()} disabled={!dirty || saving}>
          {saving ? <Spinner size={16} /> : <Save size={16} />} 保存设置
        </button>
      </div>
    </div>
  );
}

function CheckOk() {
  return <span aria-hidden="true">✓</span>;
}
