
/**
 * Dashboard: user's clipboards and administrator error logs.
 */

import { logout } from './auth.js';
import * as ui from './ui.js';
import { showAdminLogs, initAdminLogs } from './admin-logs.js';

let currentPage = 0;
let totalPages = 0;
let userEmail = '';

export async function show(user) {
    currentPage = 0;
    totalPages = 0;
    userEmail = user?.email ?? '';

    const emailEl = document.getElementById('dashboard-email');
    if (emailEl) emailEl.textContent = userEmail;

    const isAdmin = user?.role === 'ADMIN';
    const logsTab = document.getElementById('btn-admin-logs-tab');

    if (logsTab) {
        logsTab.style.display = isAdmin ? '' : 'none';
    }

    initAdminLogs();
    bindTabs(isAdmin);
    showTab('clipboards');

    await loadPage(0);

    const logoutBtn = document.getElementById('btn-dashboard-logout');
    if (logoutBtn && !logoutBtn.dataset.logoutBound) {
        logoutBtn.dataset.logoutBound = 'true';
        logoutBtn.addEventListener('click', async () => {
            await logout();
            window.location.reload();
        });
    }
}

function bindTabs(isAdmin) {
    const tabs = document.querySelectorAll('[data-dashboard-tab]');

    tabs.forEach(tab => {
        if (tab.dataset.tabBound) return;

        tab.dataset.tabBound = 'true';
        tab.addEventListener('click', async () => {
            const target = tab.dataset.dashboardTab;

            if (target === 'logs' && !isAdmin) return;

            showTab(target);

            if (target === 'logs') {
                await showAdminLogs();
            }
        });
    });
}

function showTab(name) {
    const clipboards = document.getElementById('dashboard-clipboards');
    const logs = document.getElementById('dashboard-logs');

    if (clipboards) clipboards.style.display = name === 'clipboards' ? '' : 'none';
    if (logs) logs.style.display = name === 'logs' ? '' : 'none';

    document.querySelectorAll('[data-dashboard-tab]').forEach(tab => {
        tab.classList.toggle('active', tab.dataset.dashboardTab === name);
    });
}

// Clipboard data loading

async function loadPage(page) {
    const listEl = document.getElementById('dashboard-list');
    const pageEl = document.getElementById('dashboard-pagination');

    if (!listEl) return;

    listEl.innerHTML = '<div class="loading-state">Loading...</div>';
    if (pageEl) pageEl.style.display = 'none';

    const pageSize = 20;

    try {
        const response = await fetch(
            `/api/users/me/clipboards?page=${page}&size=${pageSize}`,
            { credentials: 'include' }
        );

        if (!response.ok) {
            listEl.innerHTML = '<div class="loading-state">Failed to load clipboards.</div>';
            return;
        }

        const data = await response.json();

        currentPage = page;
        totalPages = data.totalPages;

        renderList(listEl, data.items);

        if (totalPages > 1 && pageEl) {
            renderPagination(
                pageEl,
                data.totalPages,
                page,
                data.totalElements,
                pageSize
            );
            pageEl.style.display = '';
        }
    } catch {
        listEl.innerHTML = '<div class="loading-state">Network error. Please try again.</div>';
    }
}

// Clipboard rendering

function renderList(container, items) {
    if (!items || items.length === 0) {
        container.innerHTML = `
            <div class="empty-state">
                <div class="empty-state-icon">
                    <svg width="40" height="40" viewBox="0 0 24 24"
                         fill="none" stroke="currentColor" stroke-width="1.5"
                         stroke-linecap="round" stroke-linejoin="round">
                        <rect x="9" y="9" width="13" height="13" rx="2" ry="2"/>
                        <path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>
                    </svg>
                </div>
                <p>No clipboards yet.</p>
                <a href="/create" data-link class="btn btn-primary">
                    Create your first clipboard
                </a>
            </div>`;
        return;
    }

    container.innerHTML = items.map(item => clipboardCard(item)).join('');

    container.querySelectorAll('[data-delete-code]').forEach(btn => {
        btn.addEventListener('click', () => requestDeleteConfirmation(btn.dataset.deleteCode));
    });
}

function clipboardCard(item) {
    const statusClass = item.status.toLowerCase();
    const created = formatDate(item.createdAt);
    const expires = formatDate(item.expiresAt);
    const isActive = item.status === 'ACTIVE';

    return `
        <div class="clipboard-card" data-code="${esc(item.clipboardCode)}">
            <div class="clipboard-card-main">
                <a href="/c/${esc(item.clipboardCode)}"
                   data-link class="clipboard-card-code">
                    ${esc(item.clipboardCode)}
                </a>
                <div class="clipboard-card-meta">
                    <span class="status-badge ${statusClass}">${esc(item.status)}</span>
                    <span class="clipboard-card-date">Created ${created}</span>
                    <span class="clipboard-card-date">Expires ${expires}</span>
                </div>
            </div>
            <div class="clipboard-card-actions">
                ${isActive
                    ? `<a href="/c/${esc(item.clipboardCode)}" data-link class="btn btn-secondary btn-small">Open</a>`
                    : ''}
                <button class="btn btn-danger btn-small"
                        data-delete-code="${esc(item.clipboardCode)}"
                        title="Delete clipboard">
                    Delete
                </button>
            </div>
        </div>`;
}

function renderPagination(container, total, current, totalElements, size) {
    const start = current * size + 1;
    const end = Math.min((current + 1) * size, totalElements);

    let html = `<span class="pagination-info">${start}–${end} of ${totalElements}</span>`;
    html += `<button ${current === 0 ? 'disabled' : ''} data-pg="${current - 1}">← Prev</button>`;

    const low = Math.max(0, current - 2);
    const high = Math.min(total - 1, current + 2);

    for (let i = low; i <= high; i++) {
        html += `<button ${i === current ? 'class="active"' : ''} data-pg="${i}">${i + 1}</button>`;
    }

    html += `<button ${current >= total - 1 ? 'disabled' : ''} data-pg="${current + 1}">Next →</button>`;

    container.innerHTML = html;

    container.querySelectorAll('button[data-pg]').forEach(button => {
        button.addEventListener('click', () => {
            loadPage(parseInt(button.dataset.pg, 10));
        });
    });
}

// Clipboard actions

function requestDeleteConfirmation(code) {
    ui.showDeleteModal(code, () => deleteClipboard(code));
}

async function deleteClipboard(code) {

    try {
        const response = await fetch(
            `/api/clipboards/${encodeURIComponent(code)}`,
            { method: 'DELETE', credentials: 'include' }
        );

        if (!response.ok && response.status !== 204) {
            throw new Error('Delete failed');
        }

        [...document.querySelectorAll('.clipboard-card')]
            .find(card => card.dataset.code === code)?.remove();

        await loadPage(currentPage);
    } catch (err) {
        ui.showError('dashboard-error', 'Could not delete clipboard: ' + err.message);
    }
}

// Helpers

function formatDate(value) {
    if (!value) return '—';

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return String(value);

    return date.toLocaleDateString(undefined, {
        month: 'short',
        day: 'numeric',
        year: 'numeric'
    });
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
