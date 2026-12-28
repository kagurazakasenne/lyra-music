import { useState, type FormEvent } from 'react';
import { Eye, EyeOff, LoaderCircle, LockKeyhole, Moon, ShieldCheck, Sun, UserRound } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import { LogoMark, Wordmark } from '../components/Logo';

export function LoginPage() {
  const { setupRequired, login, setup } = useAuth();
  const { theme, toggleTheme } = useTheme();
  const isSetup = setupRequired;
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);

  const onSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setError('');
    const u = username.trim();
    if (!u) {
      setError('请输入用户名');
      return;
    }
    if (isSetup) {
      if (!/^[a-zA-Z0-9][a-zA-Z0-9_.-]{2,31}$/.test(u)) {
        setError('用户名需为 3–32 位字母、数字、点、下划线或连字符，且以字母或数字开头');
        return;
      }
      if (password.length < 10) {
        setError('密码至少需要 10 个字符');
        return;
      }
      if (password !== confirm) {
        setError('两次输入的密码不一致');
        return;
      }
    }
    setBusy(true);
    try {
      if (isSetup) await setup(u, password, displayName.trim() || u);
      else await login(u, password);
    } catch (err) {
      setError(err instanceof Error ? err.message : '操作失败，请重试');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-page">
      <button type="button" className="icon-btn auth-theme" onClick={toggleTheme} aria-label={theme === 'dark' ? '切换到浅色主题' : '切换到深色主题'} title="切换主题">
        {theme === 'dark' ? <Sun size={19} /> : <Moon size={19} />}
      </button>

      <section className="auth-showcase" aria-hidden="true">
        <div className="auth-showcase__glow auth-showcase__glow--a" />
        <div className="auth-showcase__glow auth-showcase__glow--b" />
        <div className="auth-showcase__top">
          <LogoMark size={42} />
          <span className="auth-showcase__brand">Lyra</span>
        </div>
        <div className="auth-showcase__copy">
          <div className="eyebrow eyebrow--light">家庭音乐库</div>
          <h1>你的音乐，<br />安静地住在家里。</h1>
          <p>按文件夹整理，全格式播放，机械盘不被打扰。像一张熟悉的唱片，拿起来就能听。</p>
        </div>

        <div className="auth-mock" aria-hidden="true">
          <div className="auth-mock__art">
            <span className="auth-mock__disc" />
            <span className="auth-mock__rings" />
          </div>
          <div className="auth-mock__body">
            <div className="auth-mock__eyebrow">正在播放 · 漫游</div>
            <div className="auth-mock__title">晚风与旧唱片</div>
            <div className="auth-mock__sub">Lyra 漫游精选 · 128 kbps 无损直出</div>
            <div className="auth-mock__bars">
              {Array.from({ length: 34 }).map((_, i) => (
                <span key={i} style={{ height: `${18 + Math.abs(Math.sin(i * 0.72)) * 62 + (i % 4) * 4}%` }} />
              ))}
            </div>
            <div className="auth-mock__progress"><span /></div>
            <div className="auth-mock__times"><span>1:42</span><span>4:08</span></div>
          </div>
        </div>

        <div className="auth-features">
          <span><ShieldCheck size={15} /> Argon2id 强密码保护</span>
          <span>FLAC · MP3 · ALAC · APE · DSD 全格式</span>
          <span>机械盘仅手动扫描与播放时唤醒</span>
        </div>
      </section>

      <section className="auth-panel">
        <div className="auth-panel__inner">
          <div className="auth-mobile-brand"><Wordmark /></div>
          <div className="auth-heading">
            <span className="auth-kicker">{isSetup ? '首次使用' : '欢迎回来'}</span>
            <h2>{isSetup ? '创建管理员账号' : '登录 Lyra'}</h2>
            <p>{isSetup ? '这是这台服务器上的第一个账号，用于管理音乐库与家庭成员。' : '输入你的账号，继续聆听。'}</p>
          </div>

          <form className="auth-form" onSubmit={onSubmit} noValidate>
            <label className="field">
              <span className="field__label">用户名</span>
              <div className="field__control">
                <UserRound size={17} />
                <input
                  type="text"
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder={isSetup ? '例如 admin' : '输入用户名'}
                  autoComplete="username"
                  autoCapitalize="none"
                  autoCorrect="off"
                  spellCheck={false}
                  autoFocus
                  maxLength={32}
                  aria-invalid={!!error || undefined}
                />
              </div>
            </label>

            {isSetup && (
              <label className="field">
                <span className="field__label">显示名称 <em>可选</em></span>
                <div className="field__control">
                  <UserRound size={17} />
                  <input
                    type="text"
                    value={displayName}
                    onChange={(e) => setDisplayName(e.target.value)}
                    placeholder="在主页和侧边栏显示的名字"
                    autoComplete="nickname"
                    maxLength={40}
                  />
                </div>
              </label>
            )}

            <label className="field">
              <span className="field__label">密码</span>
              <div className="field__control">
                <LockKeyhole size={17} />
                <input
                  type={showPassword ? 'text' : 'password'}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder={isSetup ? '至少 10 个字符' : '输入密码'}
                  autoComplete={isSetup ? 'new-password' : 'current-password'}
                  maxLength={128}
                />
                <button
                  type="button"
                  className="field__reveal"
                  onClick={() => setShowPassword((v) => !v)}
                  aria-label={showPassword ? '隐藏密码' : '显示密码'}
                  tabIndex={-1}
                >
                  {showPassword ? <EyeOff size={17} /> : <Eye size={17} />}
                </button>
              </div>
              {isSetup && <span className="field__hint">使用密码管理器生成的长密码更安全；服务端以 Argon2id 加盐哈希保存。</span>}
            </label>

            {isSetup && (
              <label className="field">
                <span className="field__label">确认密码</span>
                <div className="field__control">
                  <LockKeyhole size={17} />
                  <input
                    type={showPassword ? 'text' : 'password'}
                    value={confirm}
                    onChange={(e) => setConfirm(e.target.value)}
                    placeholder="再输入一次密码"
                    autoComplete="new-password"
                    maxLength={128}
                  />
                </div>
              </label>
            )}

            {error && <div className="auth-error" role="alert">{error}</div>}

            <button type="submit" className="btn btn--primary btn--lg auth-submit" disabled={busy}>
              {busy ? <LoaderCircle size={19} className="spin" /> : null}
              {busy ? (isSetup ? '正在创建…' : '正在登录…') : (isSetup ? '创建并进入' : '登录')}
            </button>
          </form>

          <p className="auth-footnote">
            {isSetup ? '账号创建后，可在「我的主页」中修改资料、密码并添加家庭成员。' : '登录状态保存在 HttpOnly Cookie 中，不会写入浏览器本地存储。'}
          </p>
        </div>
      </section>
    </div>
  );
}
