
/**
 * Admin error logs: paginated list, sorting and on-demand error details.
 */

let currentPage = 0;
let totalPages = 0;
const pageSize = 20;
let sortDirection = 'desc';
let initialized = false;

export function initAdminLogs() {
    if (initialized) return;
    initialized = true;

    const listEl = document.getElementById('admin-logs-list');
    const closeBtn = document.getElementById('btn-close-admin-log-detail');
    const sortEl = document.getElementById('admin-logs-sort');

    listEl?.addEventListener('click', event => {
        const card = event.target.closest('[data-log-id]');
        if (card) loadDetail(card.dataset.logId);
    });

    listEl?.addEventListener('keydown', event => {
        const card = event.target.closest('[data-log-id]');

        if (card && (event.key === 'Enter' || event.key === ' ')) {
            event.preventDefault();
            loadDetail(card.dataset.logId);
        }
    });

    sortEl?.addEventListener('change', () => {
        sortDirection = sortEl.value === 'asc' ? 'asc' : 'desc';
        loadLogs(0);
    });

    closeBtn?.addEventListener('click', closeDetail);
}

export async function showAdminLogs() {
    initAdminLogs();
    await loadLogs(0);
}

async function loadLogs(page) {
    const listEl = document.getElementById('admin-logs-list');
    const paginationEl = document.getElementById('admin-logs-pagination');

    if (!listEl) return;

    listEl.innerHTML = '<div class="loading-state">Loading logs...</div>';
    if (paginationEl) paginationEl.style.display = 'none';
    closeDetail();

    try {
        const response = await fetch(
            `/api/admin/logs?page=${page}&size=${pageSize}&direction=${sortDirection}`,
            { credentials: 'include' }
        );

        if (!response.ok) {
            if (response.status === 401) {
                listEl.innerHTML = '<div class="loading-state">Your session has expired. Please sign in again.</div>';
            } else if (response.status === 403) {
                listEl.innerHTML = '<div class="loading-state">You do not have permission to view error logs.</div>';
            } else {
                listEl.innerHTML = `<div class="loading-state">Failed to load logs (HTTP ${response.status}).</div>`;
            }
            return;
        }

        const data = await response.json();

        currentPage = data.number ?? page;
        totalPages = data.totalPages ?? 0;

        renderLogs(listEl, data.content ?? []);

        if (totalPages > 1 && paginationEl) {
            renderPagination(
                paginationEl,
                totalPages,
                currentPage,
                data.totalElements ?? 0
            );
            paginationEl.style.display = '';
        }
    } catch {
        listEl.innerHTML = '<div class="loading-state">Network error. Please try again.</div>';
    }
}

function renderLogs(container, logs) {
    if (logs.length === 0) {
        container.innerHTML = `
            <div class="empty-state">
                <p>No error logs have been recorded.</p>
            </div>`;
        return;
    }

    container.innerHTML = logs.map(log => `
        <article class="admin-log-card"
                 data-log-id="${esc(log.id)}"
                 role="button"
                 tabindex="0"
                 aria-label="View details for error log ${esc(log.id)}">
            <div class="admin-log-main">
                <div class="admin-log-heading">
                    <strong>#${esc(log.id)}</strong>
                    <span class="admin-log-type">${esc(log.exceptionType)}</span>
                </div>
                <p class="admin-log-message">${esc(log.message || 'No message')}</p>
                <div class="admin-log-meta">
                    <span>${esc(formatDateTime(log.occurredAt))}</span>
                    <span>${esc([log.httpMethod, log.requestUri].filter(Boolean).join(' '))}</span>
                    <span>${esc(log.userEmail || 'Anonymous')}</span>
                </div>
            </div>
            <span class="admin-log-open-hint">View details →</span>
        </article>
    `).join('');
}

function renderPagination(container, total, current, totalElements) {
    const start = current * pageSize + 1;
    const end = Math.min((current + 1) * pageSize, totalElements);

    let html = `<span class="pagination-info">${start}–${end} of ${totalElements}</span>`;
    html += `<button ${current === 0 ? 'disabled' : ''} data-log-page="${current - 1}">← Prev</button>`;

    const low = Math.max(0, current - 2);
    const high = Math.min(total - 1, current + 2);

    for (let i = low; i <= high; i++) {
        html += `<button ${i === current ? 'class="active"' : ''} data-log-page="${i}">${i + 1}</button>`;
    }

    html += `<button ${current >= total - 1 ? 'disabled' : ''} data-log-page="${current + 1}">Next →</button>`;

    container.innerHTML = html;

    container.querySelectorAll('[data-log-page]').forEach(button => {
        button.addEventListener('click', () => {
            loadLogs(Number(button.dataset.logPage));
        });
    });
}

async function loadDetail(id) {
    const detailEl = document.getElementById('admin-log-detail');
    const contentEl = document.getElementById('admin-log-detail-content');

    if (!detailEl || !contentEl) return;

    detailEl.style.display = '';
    contentEl.innerHTML = '<div class="loading-state">Loading error details...</div>';
    detailEl.scrollIntoView({ behavior: 'smooth', block: 'start' });

    try {
        const response = await fetch(
            `/api/admin/logs/${encodeURIComponent(id)}`,
            { credentials: 'include' }
        );

        if (!response.ok) {
            contentEl.textContent = response.status === 404
                ? 'This log entry no longer exists.'
                : `Failed to load details (HTTP ${response.status}).`;
            return;
        }

        const log = await response.json();
        renderDetail(contentEl, log);
        detailEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
    } catch {
        contentEl.textContent = 'Network error. Please try again.';
    }
}

function renderDetail(container, log) {
    const fields = [
        ['ID', log.id],
        ['Occurred at', formatDateTime(log.occurredAt)],
        ['Exception type', log.exceptionType],
        ['Source class', log.sourceClass],
        ['Source method', log.sourceMethod],
        ['Source file', log.sourceFile],
        ['Message', log.message],
        ['HTTP method', log.httpMethod],
        ['Request URI', log.requestUri],
        ['User ID', log.userId],
        ['User email', log.userEmail],
        ['Environment', log.environment],
        ['Request parameters', log.requestParameters],
        ['Metadata', log.metadata],
        ['Cause chain', log.causeChain],
        ['Stack trace', log.stackTrace]
    ];

    container.innerHTML = fields.map(([label, value]) => `
        <section class="admin-log-detail-field">
            <h3>${esc(label)}</h3>
            <pre>${esc(value ?? '—')}</pre>
        </section>
    `).join('');
}

function closeDetail() {
    const detailEl = document.getElementById('admin-log-detail');
    if (detailEl) detailEl.style.display = 'none';
}

function formatDateTime(value) {
    if (!value) return '—';

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return String(value);

    return date.toLocaleString();
}

function esc(value) {
    return String(value ?? '').replace(/[&<>"']/g, character =>
        ({
            '&': '&amp;',
            '<': '&lt;',
            '>': '&gt;',
            '"': '&quot;',
            "'": '&#39;'
        })[character]
    );
}
