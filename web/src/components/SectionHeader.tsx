import type { ReactNode } from 'react';

interface SectionHeaderProps {
  title: string;
  subtitle?: string;
  action?: ReactNode;
}

export function SectionHeader({ title, subtitle, action }: SectionHeaderProps) {
  return (
    <div className="section-header">
      <div className="section-header__text">
        <h2 className="section-title">{title}</h2>
        {subtitle && <span className="section-subtitle">{subtitle}</span>}
      </div>
      {action && <div className="section-header__action">{action}</div>}
    </div>
  );
}
