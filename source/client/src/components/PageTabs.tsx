import type { MouseEvent } from "react";

/** Hides the alerts tab, the alerts card and the AI advice; set to true to bring them back. */
export const SHOW_ALERTS = false;

export const pageTabs = [
  { href: "/", label: "Tổng quan" },
  ...(SHOW_ALERTS ? [{ href: "/alerts", label: "Cảnh báo" }] : []),
  { href: "/forecast", label: "Dự báo" },
  { href: "/chat", label: "Trợ lý" },
];

export default function PageTabs({ onNavigate }: { onNavigate: (path: string) => void }) {
  const path = window.location.pathname;
  const follow = (event: MouseEvent<HTMLAnchorElement>, href: string) => {
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    onNavigate(href);
  };
  return <nav className="page-tabs" aria-label="Điều hướng thời tiết">
    {pageTabs.map(tab => <a key={tab.href} href={tab.href}
      aria-current={path === tab.href ? "page" : undefined}
      onClick={event => follow(event, tab.href)}>{tab.label}</a>)}
  </nav>;
}
