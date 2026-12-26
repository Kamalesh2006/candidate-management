(function () {
  'use strict';

  var AUTH_KEY = 'cm_auth_session';
  var STATUS_LABELS = {
    NEW: 'New',
    SCREENING: 'Screening',
    INTERVIEW: 'Interview',
    OFFERED: 'Offered',
    HIRED: 'Hired',
    ON_HOLD: 'On hold',
    REJECTED: 'Rejected'
  };

  var state = {
    token: null,
    username: null,
    roles: [],
    departments: [],
    page: 0,
    size: 20,
    sortBy: 'updatedAt',
    sortDir: 'desc',
    advancedFilters: [],
    skillsCatalog: [],
    totalPages: 0,
    totalElements: 0,
    candidates: [],
    selectedIds: new Set(),
    selectedCandidate: null,
    selectedWhereabouts: null,
    selectedCompensation: null,
    selectedHistory: [],
    pendingConfirm: null,
    pendingRoute: null,
    photoUrls: {},
    photoLoading: {},
    thumbUrls: {},
    thumbLoading: {},
    formPhotoFile: null,
    formPhotoRemoved: false,
    formPhotoPreviewUrl: null,
    formHadExistingPhoto: false,
    csvFile: null,
    csvPollTimer: null,
    searchTimer: null
  };

  function el(id) {
    return document.getElementById(id);
  }

  function escapeHtml(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function formatCandidateId(id) {
    return 'CND-' + String(id).padStart(4, '0');
  }

  function getInitials(firstName, lastName) {
    var first = (firstName || '').trim();
    var last = (lastName || '').trim();
    if (first && last) {
      return (first.charAt(0) + last.charAt(0)).toUpperCase();
    }
    var single = first || last;
    if (!single) return '?';
    var parts = single.split(/\s+/).filter(Boolean);
    if (parts.length >= 2) {
      return (parts[0].charAt(0) + parts[parts.length - 1].charAt(0)).toUpperCase();
    }
    return single.slice(0, 2).toUpperCase();
  }

  function renderAvatarContent(node, url, initials) {
    if (!node) return;
    if (url) {
      node.innerHTML = '<img src="' + escapeHtml(url) + '" alt="">';
    } else {
      node.textContent = initials || '?';
    }
  }

  function revokePhotoUrl(id) {
    var key = String(id);
    if (state.photoUrls[key]) {
      URL.revokeObjectURL(state.photoUrls[key]);
      delete state.photoUrls[key];
    }
    delete state.photoLoading[key];
    if (state.thumbUrls[key]) {
      URL.revokeObjectURL(state.thumbUrls[key]);
      delete state.thumbUrls[key];
    }
    delete state.thumbLoading[key];
  }

  function clearAllPhotoUrls() {
    Object.keys(state.photoUrls).forEach(function (k) {
      URL.revokeObjectURL(state.photoUrls[k]);
    });
    Object.keys(state.thumbUrls).forEach(function (k) {
      URL.revokeObjectURL(state.thumbUrls[k]);
    });
    state.photoUrls = {};
    state.photoLoading = {};
    state.thumbUrls = {};
    state.thumbLoading = {};
  }

  function clearFormPhotoPreviewUrl() {
    if (state.formPhotoPreviewUrl) {
      URL.revokeObjectURL(state.formPhotoPreviewUrl);
      state.formPhotoPreviewUrl = null;
    }
  }

  async function ensureCandidatePhotoUrl(id, hasPhoto) {
    var key = String(id);
    if (!hasPhoto) {
      revokePhotoUrl(key);
      return null;
    }
    if (state.photoUrls[key]) {
      return state.photoUrls[key];
    }
    if (state.photoLoading[key]) {
      return state.photoLoading[key];
    }
    var promise = fetch('/api/v1/candidates/' + id + '/photo', {
      headers: state.token ? { 'Authorization': 'Bearer ' + state.token } : {}
    }).then(function (res) {
      if (!res.ok) return null;
      return res.blob().then(function (blob) {
        var url = URL.createObjectURL(blob);
        state.photoUrls[key] = url;
        return url;
      });
    }).catch(function () {
      return null;
    }).finally(function () {
      delete state.photoLoading[key];
    });
    state.photoLoading[key] = promise;
    return promise;
  }

  async function ensureCandidateThumbUrl(id, hasPhoto) {
    var key = String(id);
    if (!hasPhoto) {
      return null;
    }
    if (state.thumbUrls[key]) {
      return state.thumbUrls[key];
    }
    if (state.thumbLoading[key]) {
      return state.thumbLoading[key];
    }
    var promise = fetch('/api/v1/candidates/' + id + '/photo/thumbnail', {
      headers: state.token ? { 'Authorization': 'Bearer ' + state.token } : {}
    }).then(function (res) {
      if (!res.ok) return null;
      return res.blob().then(function (blob) {
        var url = URL.createObjectURL(blob);
        state.thumbUrls[key] = url;
        return url;
      });
    }).catch(function () {
      return null;
    }).finally(function () {
      delete state.thumbLoading[key];
    });
    state.thumbLoading[key] = promise;
    return promise;
  }

  function applyPhotoToDom(id, fullUrl, thumbUrl) {
    var key = String(id);
    var listUrl = thumbUrl !== undefined ? thumbUrl : fullUrl;
    document.querySelectorAll('[data-avatar-id="' + key + '"]').forEach(function (node) {
      renderAvatarContent(node, listUrl, node.getAttribute('data-initials') || '?');
    });
    if (state.selectedCandidate && String(state.selectedCandidate.id) === key) {
      var detailAvatar = el('detail-avatar');
      if (detailAvatar) {
        renderAvatarContent(detailAvatar, fullUrl, getInitials(state.selectedCandidate.firstName, state.selectedCandidate.lastName));
      }
    }
  }

  function hydrateCandidatePhotos(list) {
    (list || []).forEach(function (c) {
      if (!c || !c.hasPhoto) return;
      var key = String(c.id);
      if (state.thumbUrls[key]) {
        document.querySelectorAll('[data-avatar-id="' + key + '"]').forEach(function (node) {
          renderAvatarContent(node, state.thumbUrls[key], node.getAttribute('data-initials') || '?');
        });
        return;
      }
      ensureCandidateThumbUrl(c.id, true).then(function (url) {
        if (url) {
          document.querySelectorAll('[data-avatar-id="' + key + '"]').forEach(function (node) {
            renderAvatarContent(node, url, node.getAttribute('data-initials') || '?');
          });
        }
      });
    });
  }

  function updateFormPhotoPreview() {
    var preview = el('form-photo-preview');
    var removeBtn = el('form-photo-remove-btn');
    var btnLabel = el('form-photo-btn-label');
    var meta = el('form-photo-meta');
    if (!preview) return;
    var initials = getInitials(el('form-first-name').value, el('form-last-name').value);
    var editId = el('form-id').value;
    var url = null;
    if (state.formPhotoPreviewUrl) {
      url = state.formPhotoPreviewUrl;
      meta.textContent = state.formPhotoFile
        ? state.formPhotoFile.name + ' (' + (state.formPhotoFile.size / 1024).toFixed(0) + ' KB)'
        : 'JPG, PNG, or WebP · Max 2 MB';
    } else if (!state.formPhotoRemoved && editId && state.formHadExistingPhoto && state.photoUrls[String(editId)]) {
      url = state.photoUrls[String(editId)];
      meta.textContent = 'Current profile photo · Max 2 MB to replace';
    } else {
      meta.textContent = 'JPG, PNG, or WebP · Max 2 MB';
    }
    renderAvatarContent(preview, url, initials);
    var hasVisiblePhoto = Boolean(state.formPhotoFile || (!state.formPhotoRemoved && editId && state.formHadExistingPhoto));
    preview.classList.toggle('app-avatar-clickable', Boolean(url));
    preview.title = url ? 'Click to view full photo' : '';
    if (removeBtn) removeBtn.hidden = !hasVisiblePhoto;
    if (btnLabel) btnLabel.textContent = hasVisiblePhoto ? 'Change photo' : 'Choose photo';
  }

  async function openPhotoViewerForCandidate(candidate) {
    if (!candidate || !candidate.hasPhoto) return;
    var modal = el('photo-viewer-modal');
    var titleEl = el('photo-viewer-title');
    var dimsEl = el('photo-viewer-dims');
    var statusEl = el('photo-viewer-status');
    var imgEl = el('photo-viewer-img');

    titleEl.textContent = (candidate.firstName + ' ' + candidate.lastName).trim() || 'Profile photo';
    dimsEl.textContent = 'Loading full image...';
    statusEl.textContent = 'Loading full-resolution photo...';
    statusEl.hidden = false;
    imgEl.hidden = true;
    imgEl.removeAttribute('src');
    modal.showModal();

    var url = await ensureCandidatePhotoUrl(candidate.id, true);
    if (!modal.open) return;
    if (!url) {
      dimsEl.textContent = 'Unavailable';
      statusEl.textContent = 'Unable to load full-resolution photo.';
      return;
    }
    imgEl.onload = function () {
      dimsEl.textContent = imgEl.naturalWidth + ' × ' + imgEl.naturalHeight + ' px';
      statusEl.hidden = true;
      imgEl.hidden = false;
    };
    imgEl.onerror = function () {
      dimsEl.textContent = 'Unavailable';
      statusEl.textContent = 'Unable to display photo.';
      statusEl.hidden = false;
      imgEl.hidden = true;
    };
    imgEl.alt = titleEl.textContent + ' profile photo';
    imgEl.src = url;
  }

  function openPhotoViewerFromUrl(title, url) {
    if (!url) return;
    var modal = el('photo-viewer-modal');
    var titleEl = el('photo-viewer-title');
    var dimsEl = el('photo-viewer-dims');
    var statusEl = el('photo-viewer-status');
    var imgEl = el('photo-viewer-img');

    titleEl.textContent = title || 'Profile photo';
    dimsEl.textContent = 'Loading full image...';
    statusEl.hidden = true;
    imgEl.hidden = true;
    imgEl.onload = function () {
      dimsEl.textContent = imgEl.naturalWidth + ' × ' + imgEl.naturalHeight + ' px';
      imgEl.hidden = false;
    };
    imgEl.alt = titleEl.textContent + ' profile photo';
    imgEl.src = url;
    modal.showModal();
  }

  function syncCandidateHasPhoto(candidateId, hasPhoto) {
    var key = String(candidateId);
    state.candidates = state.candidates.map(function (c) {
      return String(c.id) === key ? Object.assign({}, c, { hasPhoto: hasPhoto }) : c;
    });
    if (state.selectedCandidate && String(state.selectedCandidate.id) === key) {
      state.selectedCandidate = Object.assign({}, state.selectedCandidate, { hasPhoto: hasPhoto });
    }
  }

  async function uploadCandidatePhoto(candidateId, file) {
    var fd = new FormData();
    fd.append('file', file);
    await apiFetch('/api/v1/candidates/' + candidateId + '/photo', {
      method: 'PUT',
      body: fd
    });
    revokePhotoUrl(candidateId);
    var fullUrl = await ensureCandidatePhotoUrl(candidateId, true);
    var thumbUrl = await ensureCandidateThumbUrl(candidateId, true);
    syncCandidateHasPhoto(candidateId, true);
    applyPhotoToDom(candidateId, fullUrl, thumbUrl || fullUrl);
    return fullUrl;
  }

  async function removeCandidatePhoto(candidateId) {
    await apiFetch('/api/v1/candidates/' + candidateId + '/photo', {
      method: 'DELETE'
    });
    revokePhotoUrl(candidateId);
    syncCandidateHasPhoto(candidateId, false);
    applyPhotoToDom(candidateId, null, null);
  }

  function formatDate(iso) {
    if (!iso) return '—';
    var d = new Date(iso);
    if (isNaN(d.getTime())) return String(iso);
    return d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
  }

  function formatMoney(amount, currency) {
    if (amount == null || amount === '') return '—';
    var cur = (currency || 'INR').toUpperCase();
    try {
      return new Intl.NumberFormat(cur === 'INR' ? 'en-IN' : 'en-US', {
        style: 'currency',
        currency: cur,
        maximumFractionDigits: 0
      }).format(Number(amount));
    } catch (e) {
      return cur + ' ' + Number(amount).toLocaleString();
    }
  }

  function statusBadgeClass(status) {
    if (status === 'HIRED' || status === 'OFFERED') return 'bg-success-container text-on-success-container';
    if (status === 'INTERVIEW' || status === 'SCREENING' || status === 'ON_HOLD') return 'bg-warning-container text-on-warning-container';
    if (status === 'REJECTED') return 'bg-tertiary-container text-on-tertiary-container';
    return 'bg-secondary-container text-on-secondary-container';
  }

  function hasRole() {
    for (var i = 0; i < arguments.length; i++) {
      var target = arguments[i];
      if (state.roles.indexOf(target) !== -1 || state.roles.indexOf('ROLE_' + target) !== -1) {
        return true;
      }
    }
    return false;
  }

  function canWriteCandidate() { return hasRole('ADMIN', 'HR', 'RECRUITER'); }
  function isHrOrAdmin() { return hasRole('ADMIN', 'HR'); }

  function primaryRoleLabel() {
    if (hasRole('ADMIN')) return 'ADMIN';
    if (hasRole('HR')) return 'HR';
    if (hasRole('RECRUITER')) return 'RECRUITER';
    if (hasRole('INTERVIEWER')) return 'INTERVIEWER';
    return (state.roles[0] || 'USER').replace(/^ROLE_/, '');
  }

  function showToast(message, type) {
    var container = el('toast-container');
    var node = document.createElement('div');
    node.className = 'app-toast fs-12px fw-600' +
      (type === 'success' ? ' app-toast-success' : type === 'error' ? ' app-toast-error' : '');
    if (type === 'error') {
      node.setAttribute('role', 'alert');
    }
    node.textContent = message;
    container.appendChild(node);

    // Re-promote popover to the top layer so toasts appear above open <dialog>.showModal() overlays.
    if (typeof container.showPopover === 'function') {
      try {
        if (container.matches(':popover-open')) {
          container.hidePopover();
        }
        container.showPopover();
      } catch (e) {}
    }

    var ttl = type === 'error' ? 5000 : 3500;
    setTimeout(function () {
      if (node.parentNode) node.parentNode.removeChild(node);
      if (container.children.length === 0 && typeof container.hidePopover === 'function') {
        try {
          if (container.matches(':popover-open')) container.hidePopover();
        } catch (e) {}
      }
    }, ttl);
  }

  function formatApiError(data, fallback) {
    if (!data) return fallback;
    var parts = [];
    if (data.reason) parts.push(data.reason);
    else if (data.message) parts.push(data.message);
    if (data.fieldErrors && typeof data.fieldErrors === 'object') {
      Object.keys(data.fieldErrors).forEach(function (k) {
        parts.push(k + ': ' + data.fieldErrors[k]);
      });
    }
    return parts.join(' · ') || fallback;
  }

  var CANDIDATE_FIELD_MAP = {
    firstName: 'form-first-name',
    lastName: 'form-last-name',
    email: 'form-email',
    phone: 'form-phone',
    yearsExperience: 'form-experience',
    currentTitle: 'form-title',
    currentCompany: 'form-company',
    currentDepartmentCode: 'form-department',
    status: 'form-status',
    skills: 'form-skills',
    resumeUrl: 'form-resume-url',
    notes: 'form-notes'
  };

  var WHEREABOUTS_FIELD_MAP = {
    city: 'wb-city',
    country: 'wb-country',
    workMode: 'wb-mode',
    preferredLocation: 'wb-preferred',
    addressLine: 'wb-address',
    state: 'wb-state',
    postalCode: 'wb-postal'
  };

  var COMPENSATION_FIELD_MAP = {
    currentSalary: 'comp-current',
    expectedSalary: 'comp-expected',
    currency: 'comp-currency',
    noticePeriodDays: 'comp-notice'
  };

  var TRANSFER_FIELD_MAP = {
    departmentCode: 'tr-department',
    roleTitle: 'tr-role-title',
    effectiveDate: 'tr-date',
    notes: 'tr-notes'
  };

  function clearInputError(input) {
    if (!input) return;
    input.classList.remove('app-input-error');
    input.removeAttribute('aria-invalid');
    var errId = input.getAttribute('aria-describedby');
    if (errId && errId.indexOf('-error') !== -1) {
      var msgEl = el(errId);
      if (msgEl && msgEl.parentNode) msgEl.parentNode.removeChild(msgEl);
      input.removeAttribute('aria-describedby');
    }
  }

  function clearFormErrors(form, bannerEl) {
    if (bannerEl) {
      bannerEl.textContent = '';
      bannerEl.hidden = true;
    }
    if (!form) return;
    form.querySelectorAll('.app-input-error').forEach(function (input) {
      input.classList.remove('app-input-error');
      input.removeAttribute('aria-invalid');
      var errId = input.getAttribute('aria-describedby');
      if (errId && errId.indexOf('-error') !== -1) {
        input.removeAttribute('aria-describedby');
      }
    });
    form.querySelectorAll('.app-field-error').forEach(function (node) {
      if (node.getAttribute('data-dynamic-error') === 'true') {
        if (node.parentNode) node.parentNode.removeChild(node);
      } else {
        node.textContent = '';
        node.hidden = true;
      }
    });
  }

  var PHONE_COUNTRIES = [
    { iso: 'IN', name: 'India', code: '+91', sample: '9845012345' },
    { iso: 'US', name: 'United States', code: '+1', sample: '4155550199' },
    { iso: 'GB', name: 'United Kingdom', code: '+44', sample: '7700900123' },
    { iso: 'SG', name: 'Singapore', code: '+65', sample: '81234567' },
    { iso: 'AU', name: 'Australia', code: '+61', sample: '412345678' },
    { iso: 'AE', name: 'UAE', code: '+971', sample: '501234567' },
    { iso: 'DE', name: 'Germany', code: '+49', sample: '15123456789' },
    { iso: 'FR', name: 'France', code: '+33', sample: '612345678' },
    { iso: 'NL', name: 'Netherlands', code: '+31', sample: '612345678' },
    { iso: 'IE', name: 'Ireland', code: '+353', sample: '871234567' },
    { iso: 'CH', name: 'Switzerland', code: '+41', sample: '791234567' },
    { iso: 'JP', name: 'Japan', code: '+81', sample: '9012345678' },
    { iso: 'KR', name: 'South Korea', code: '+82', sample: '1012345678' },
    { iso: 'CN', name: 'China', code: '+86', sample: '13800138000' },
    { iso: 'MY', name: 'Malaysia', code: '+60', sample: '123456789' },
    { iso: 'ID', name: 'Indonesia', code: '+62', sample: '81234567890' },
    { iso: 'PH', name: 'Philippines', code: '+63', sample: '9171234567' },
    { iso: 'NZ', name: 'New Zealand', code: '+64', sample: '211234567' },
    { iso: 'BR', name: 'Brazil', code: '+55', sample: '11987654321' },
    { iso: 'MX', name: 'Mexico', code: '+52', sample: '5512345678' },
    { iso: 'ZA', name: 'South Africa', code: '+27', sample: '821234567' },
    { iso: 'OTHER', name: 'Other', code: '', sample: '+CC-9845012345' }
  ];

  var DEFAULT_PHONE_CODE = '+91';

  function populatePhoneCountrySelect() {
    var select = el('form-phone-country');
    if (!select) return;
    select.innerHTML = PHONE_COUNTRIES.map(function (c) {
      var label = c.code ? c.iso + ' ' + c.code : 'Other';
      return '<option value="' + escapeHtml(c.code) + '" title="' + escapeHtml(c.name) + '">' + escapeHtml(label) + '</option>';
    }).join('');
    select.value = DEFAULT_PHONE_CODE;
    updatePhonePlaceholder();
  }

  function updatePhonePlaceholder() {
    var select = el('form-phone-country');
    var input = el('form-phone');
    if (!select || !input) return;
    var code = select.value;
    var match = PHONE_COUNTRIES.find(function (c) { return c.code === code; });
    input.placeholder = match ? match.sample : '9845012345';
  }

  function applyPhoneValue(rawPhone) {
    var select = el('form-phone-country');
    var input = el('form-phone');
    if (!select || !input) return;
    var trimmed = (rawPhone || '').trim();
    if (!trimmed) {
      select.value = DEFAULT_PHONE_CODE;
      input.value = '';
      updatePhonePlaceholder();
      return;
    }
    var sorted = PHONE_COUNTRIES
      .filter(function (c) { return Boolean(c.code); })
      .sort(function (a, b) { return b.code.length - a.code.length; });
    for (var i = 0; i < sorted.length; i++) {
      var code = sorted[i].code;
      if (trimmed === code || trimmed.indexOf(code + '-') === 0 || trimmed.indexOf(code + ' ') === 0) {
        select.value = code;
        input.value = trimmed.slice(code.length).replace(/^[-\s]+/, '');
        updatePhonePlaceholder();
        return;
      }
      if (trimmed.indexOf(code) === 0 && trimmed.length > code.length && /^[0-9(]/.test(trimmed.charAt(code.length))) {
        select.value = code;
        input.value = trimmed.slice(code.length);
        updatePhonePlaceholder();
        return;
      }
    }
    // Unlisted country code or local format: preserve verbatim without losing digits.
    select.value = '';
    input.value = trimmed;
    updatePhonePlaceholder();
  }

  function buildPhoneValue() {
    var select = el('form-phone-country');
    var input = el('form-phone');
    if (!input) return null;
    var raw = input.value.trim();
    if (!raw) return null;
    // Respect pasted/typed full international numbers starting with '+'.
    if (raw.charAt(0) === '+') return raw;
    var prefix = select ? select.value : '';
    if (!prefix) return raw;
    return prefix + '-' + raw.replace(/^[-\s]+/, '');
  }

  function showInputError(input, message) {
    if (!input || !input.parentNode) return false;
    var errId = input.id + '-error';
    var anchor = input.closest('.app-phone-group') || input;
    var existing = el(errId);
    if (existing) {
      existing.textContent = message;
    } else {
      var p = document.createElement('p');
      p.id = errId;
      p.className = 'app-field-error';
      p.setAttribute('data-dynamic-error', 'true');
      p.setAttribute('role', 'alert');
      p.textContent = message;
      anchor.insertAdjacentElement('afterend', p);
    }
    input.classList.add('app-input-error');
    input.setAttribute('aria-invalid', 'true');
    input.setAttribute('aria-describedby', errId);
    return true;
  }

  function applyFormError(form, bannerEl, err, fieldMap) {
    clearFormErrors(form, bannerEl);
    var data = err && err.payload;
    var fieldErrors = data && data.fieldErrors && typeof data.fieldErrors === 'object'
      ? data.fieldErrors
      : null;

    var unmapped = [];
    var firstInvalid = null;

    if (fieldErrors) {
      var keys = Object.keys(fieldErrors);
      keys.forEach(function (key) {
        var baseKey = key.replace(/\[.*$/, '');
        var inputId = fieldMap ? fieldMap[key] || fieldMap[baseKey] : null;
        var input = inputId ? el(inputId) : null;
        var message = String(fieldErrors[key] || '').trim();
        if (!message) return;
        if (input && input.offsetParent !== null && showInputError(input, message)) {
          if (!firstInvalid) firstInvalid = input;
        } else {
          unmapped.push(key + ': ' + message);
        }
      });

      if (firstInvalid) {
        firstInvalid.focus();
      }
      if (unmapped.length > 0 && bannerEl) {
        bannerEl.textContent = unmapped.join(' · ');
        bannerEl.hidden = false;
      } else if (!firstInvalid && bannerEl) {
        bannerEl.textContent = err.message || 'Validation failed.';
        bannerEl.hidden = false;
      }
      if (bannerEl && !bannerEl.hidden && !firstInvalid && typeof bannerEl.scrollIntoView === 'function') {
        bannerEl.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      }
      var toastSummary = (unmapped.length > 0 ? unmapped.join(' · ') : (err && err.message ? err.message : 'Validation failed.'));
      showToast(toastSummary, 'error');
      return;
    }

    var msg = err && err.message ? err.message : 'Request failed.';
    if (bannerEl) {
      bannerEl.textContent = msg;
      bannerEl.hidden = false;
      if (typeof bannerEl.scrollIntoView === 'function') {
        bannerEl.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
      }
    }
    showToast(msg, 'error');
  }

  function wireFieldErrorClear(form) {
    if (!form) return;
    function handle(e) {
      if (e.target && e.target.classList && e.target.classList.contains('app-input-error')) {
        clearInputError(e.target);
      }
    }
    form.addEventListener('input', handle);
    form.addEventListener('change', handle);
  }

  function uuid() {
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
      return window.crypto.randomUUID();
    }
    return 'idemp-' + Date.now() + '-' + Math.random().toString(16).slice(2);
  }

  function saveSession() {
    try {
      sessionStorage.setItem(AUTH_KEY, JSON.stringify({
        token: state.token,
        username: state.username,
        roles: state.roles
      }));
    } catch (e) {}
  }

  function clearSession() {
    state.token = null;
    state.username = null;
    state.roles = [];
    clearAllPhotoUrls();
    clearFormPhotoPreviewUrl();
    state.selectedIds.clear();
    syncBulkBar();
    stopCsvPolling();
    try { sessionStorage.removeItem(AUTH_KEY); } catch (e) {}
  }

  function restoreSession() {
    try {
      var raw = sessionStorage.getItem(AUTH_KEY);
      if (!raw) return false;
      var parsed = JSON.parse(raw);
      if (parsed && parsed.token) {
        state.token = parsed.token;
        state.username = parsed.username || '';
        state.roles = Array.isArray(parsed.roles) ? parsed.roles : [];
        return true;
      }
    } catch (e) {}
    return false;
  }

  async function apiFetch(path, options) {
    var opts = Object.assign({}, options || {});
    var headers = Object.assign({}, opts.headers || {});
    if (state.token) {
      headers['Authorization'] = 'Bearer ' + state.token;
    }
    if (opts.body && !(opts.body instanceof FormData) && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json';
    }
    opts.headers = headers;

    var res = await fetch(path, opts);
    if (res.status === 401 && path !== '/api/v1/auth/token') {
      clearSession();
      showLoginView('Your session expired. Please sign in again.');
      throw new Error('Unauthorized');
    }
    if (res.status === 204) return null;

    var data = null;
    var text = await res.text();
    if (text) {
      try { data = JSON.parse(text); } catch (e) { data = { message: text }; }
    }
    if (!res.ok) {
      var err = new Error(formatApiError(data, 'Request failed (' + res.status + ')'));
      err.status = res.status;
      err.payload = data;
      throw err;
    }
    return data;
  }

  /* ---------------- VIEW ROUTING ---------------- */
  var LIST_ROUTE = '/candidates/list';

  function detailsRoute(id) {
    return '/candidates/' + encodeURIComponent(String(id)) + '/details';
  }

  function parseRoute(pathname) {
    var path = (pathname || window.location.pathname || '/').replace(/\/+$/, '') || '/';
    var detailsMatch = path.match(/^\/candidates\/(\d+)\/details$/);
    if (detailsMatch) {
      return { view: 'details', id: Number(detailsMatch[1]) };
    }
    return { view: 'list' };
  }

  function navigateTo(path, replace) {
    if (!window.history || typeof window.history.pushState !== 'function') return;
    if (window.location.pathname === path) return;
    if (replace) {
      window.history.replaceState({}, '', path);
    } else {
      window.history.pushState({}, '', path);
    }
  }

  function showLoginView(message) {
    el('view-login').hidden = false;
    el('app-shell').hidden = true;
    var errBox = el('login-error');
    if (message) {
      el('login-error-text').textContent = message;
      errBox.hidden = false;
    } else {
      errBox.hidden = true;
    }
  }

  function showDirectoryView(skipPush, replace) {
    el('view-login').hidden = true;
    el('app-shell').hidden = false;
    el('view-list').hidden = false;
    el('view-details').hidden = true;
    applyRoleUi();
    if (!skipPush) {
      navigateTo(LIST_ROUTE, replace);
    }
  }

  function showDetailsView(id, skipPush, replace) {
    el('view-login').hidden = true;
    el('app-shell').hidden = false;
    el('view-list').hidden = true;
    el('view-details').hidden = false;
    applyRoleUi();
    if (!skipPush && id != null) {
      navigateTo(detailsRoute(id), replace);
    }
  }

  async function applyCurrentRoute(replace) {
    var route = parseRoute(window.location.pathname);
    if (route.view === 'details') {
      await openCandidateDetails(route.id, false, { replace: replace, fallbackToArchived: true });
    } else {
      showDirectoryView(false, replace);
      await loadCandidates();
    }
  }

  function applyRoleUi() {
    var roleLabel = primaryRoleLabel();
    el('nav-user-role').textContent = state.username ? state.username + ' · ' + roleLabel : roleLabel;
    el('export-csv-btn').hidden = !isHrOrAdmin();
    el('open-csv-btn').hidden = !isHrOrAdmin();
    el('open-add-btn').hidden = !canWriteCandidate();

    var banner = el('role-banner-copy');
    if (isHrOrAdmin()) {
      banner.textContent = roleLabel + ' view: full CRUD permissions, compensation, whereabouts, archive/restore, and bulk CSV import.';
    } else if (hasRole('RECRUITER')) {
      banner.textContent = 'Recruiter view: create, edit, transfer departments, and manage pipeline status (compensation and full address restricted).';
    } else {
      banner.textContent = 'Interviewer view (read-only): browse candidate summaries, skills, and department history.';
    }

    var noticeTitle = el('access-notice-title');
    var noticeBody = el('access-notice-body');
    populateAdvancedFilterFields();
    if (isHrOrAdmin()) {
      noticeTitle.textContent = roleLabel + ' access active';
      noticeBody.textContent = 'You can edit profiles, skills, compensation, full whereabouts, transfers, and archive/restore records.';
    } else if (hasRole('RECRUITER')) {
      noticeTitle.textContent = 'Recruiter access active';
      noticeBody.textContent = 'You can update profiles, city/work mode, status, and department transfers. Compensation and street address are restricted to HR / Admin.';
    } else {
      noticeTitle.textContent = 'Interviewer read-only view';
      noticeBody.textContent = 'You can view candidate profiles, skills, and department mobility. Contact HR or a recruiter to make updates.';
    }
  }

  /* ---------------- DEPARTMENTS ---------------- */
  async function loadDepartments() {
    try {
      state.departments = await apiFetch('/api/v1/departments');
      populateDepartmentSelects();
    } catch (e) {
      if (e.message !== 'Unauthorized') showToast(e.message, 'error');
    }
  }

  function populateDepartmentSelects() {
    var filterSel = el('dept-filter');
    var formSel = el('form-department');
    var trSel = el('tr-department');
    var prevFilter = filterSel.value;

    filterSel.innerHTML = '<option value="">All departments</option>';
    formSel.innerHTML = '<option value="">None</option>';
    trSel.innerHTML = '';

    state.departments.forEach(function (d) {
      var label = d.name + ' (' + d.code + ')';
      filterSel.insertAdjacentHTML('beforeend', '<option value="' + escapeHtml(d.code) + '">' + escapeHtml(label) + '</option>');
      formSel.insertAdjacentHTML('beforeend', '<option value="' + escapeHtml(d.code) + '">' + escapeHtml(label) + '</option>');
      trSel.insertAdjacentHTML('beforeend', '<option value="' + escapeHtml(d.code) + '">' + escapeHtml(label) + '</option>');
    });
    if (prevFilter) filterSel.value = prevFilter;
  }

  /* ---------------- ADVANCED FILTERS & SORT ---------------- */
  var FILTER_FIELDS = [
    { value: 'skills', label: 'Skill', type: 'string', placeholder: 'e.g. Java or Java,Spring Boot' },
    { value: 'previousDepartment', label: 'Previous department', type: 'string', placeholder: 'e.g. PLATFORM' },
    { value: 'currentDepartment', label: 'Current department', type: 'string', placeholder: 'e.g. ENG' },
    { value: 'yearsExperience', label: 'Years experience', type: 'number', placeholder: 'e.g. 5' },
    { value: 'workMode', label: 'Work mode', type: 'string', placeholder: 'ONSITE, HYBRID, REMOTE' },
    { value: 'city', label: 'City / location', type: 'string', placeholder: 'e.g. Bengaluru' },
    { value: 'country', label: 'Country', type: 'string', placeholder: 'e.g. India' },
    { value: 'currentTitle', label: 'Designation / title', type: 'string', placeholder: 'e.g. Senior Java Engineer' },
    { value: 'currentCompany', label: 'Company', type: 'string', placeholder: 'e.g. FinCore Labs' },
    { value: 'firstName', label: 'First name', type: 'string', placeholder: 'e.g. Ananya' },
    { value: 'lastName', label: 'Last name', type: 'string', placeholder: 'e.g. Rao' },
    { value: 'email', label: 'Email', type: 'string', placeholder: 'e.g. example.com' },
    { value: 'phone', label: 'Phone', type: 'string', placeholder: 'e.g. +91' },
    { value: 'notes', label: 'Notes', type: 'string', placeholder: 'e.g. microservices' },
    { value: 'status', label: 'Status', type: 'string', placeholder: 'NEW, SCREENING, INTERVIEW...' },
    { value: 'id', label: 'Candidate ID', type: 'number', placeholder: 'e.g. 1' },
    { value: 'expectedSalary', label: 'Expected salary (HR/Admin)', type: 'number', hrOnly: true, placeholder: 'e.g. 2000000' },
    { value: 'currentSalary', label: 'Current salary (HR/Admin)', type: 'number', hrOnly: true, placeholder: 'e.g. 1500000' },
    { value: 'addressLine', label: 'Address line (HR/Admin)', type: 'string', hrOnly: true, placeholder: 'e.g. MG Road' },
    { value: 'postalCode', label: 'Postal code (HR/Admin)', type: 'string', hrOnly: true, placeholder: 'e.g. 560001' }
  ];

  function populateAdvancedFilterFields() {
    var sel = el('adv-field');
    if (!sel) return;
    var prev = sel.value;
    sel.innerHTML = '';
    FILTER_FIELDS.forEach(function (f) {
      if (f.hrOnly && !isHrOrAdmin()) return;
      sel.insertAdjacentHTML('beforeend', '<option value="' + escapeHtml(f.value) + '">' + escapeHtml(f.label) + '</option>');
    });
    if (prev && Array.from(sel.options).some(function (o) { return o.value === prev; })) {
      sel.value = prev;
    }
    updateAdvPlaceholder();
  }

  function updateAdvPlaceholder() {
    var sel = el('adv-field');
    var input = el('adv-value');
    if (!sel || !input) return;
    var meta = FILTER_FIELDS.find(function (f) { return f.value === sel.value; });
    input.placeholder = meta ? meta.placeholder : 'Value';
    if (sel.value === 'skills') {
      input.setAttribute('list', 'skills-datalist');
    } else {
      input.removeAttribute('list');
    }
  }

  async function loadSkillsCatalog() {
    try {
      state.skillsCatalog = await apiFetch('/api/v1/skills');
      var dl = el('skills-datalist');
      if (dl && Array.isArray(state.skillsCatalog)) {
        dl.innerHTML = state.skillsCatalog.map(function (s) {
          return '<option value="' + escapeHtml(s) + '"></option>';
        }).join('');
      }
    } catch (e) {}
  }

  function coerceFilterValue(field, op, raw) {
    var meta = FILTER_FIELDS.find(function (f) { return f.value === field; });
    var isNum = meta && meta.type === 'number';
    if (op === 'in') {
      return raw.split(',').map(function (s) { return s.trim(); }).filter(Boolean).map(function (v) {
        return isNum && !isNaN(Number(v)) ? Number(v) : v;
      });
    }
    if (isNum && !isNaN(Number(raw))) return Number(raw);
    if (field === 'archived') return raw.toLowerCase() === 'true';
    return raw;
  }

  function renderFilterChips() {
    var wrap = el('active-filter-chips');
    var badge = el('active-filter-count');
    if (badge) {
      badge.textContent = String(state.advancedFilters.length);
      badge.hidden = state.advancedFilters.length === 0;
    }
    if (!wrap) return;
    if (state.advancedFilters.length === 0) {
      wrap.innerHTML = '<span class="fs-12px text-muted">No extra filters applied.</span>';
      return;
    }
    wrap.innerHTML = state.advancedFilters.map(function (f, idx) {
      var meta = FILTER_FIELDS.find(function (m) { return m.value === f.filterBy; });
      var label = meta ? meta.label : f.filterBy;
      var valText = Array.isArray(f.value) ? f.value.join(', ') : String(f.value);
      return '<span class="app-badge bg-secondary-container text-on-secondary-container">' +
        escapeHtml(label + ' ' + f.operation + ' ' + valText) +
        ' <button type="button" data-remove-filter="' + idx + '" aria-label="Remove filter" class="border-0 bg-transparent p-0 text-on-secondary-container fw-700 cursor-pointer">×</button>' +
      '</span>';
    }).join('');
  }

  function syncSortUi() {
    el('sort-by-select').value = state.sortBy;
    el('sort-dir-label').textContent = state.sortDir === 'asc' ? 'Asc' : 'Desc';
    el('sort-dir-icon').textContent = state.sortDir === 'asc' ? 'arrow_upward' : 'arrow_downward';
    document.querySelectorAll('.app-sort-btn').forEach(function (btn) {
      var field = btn.getAttribute('data-sort');
      var ind = btn.querySelector('.sort-indicator');
      if (field === state.sortBy) {
        btn.classList.add('is-sorted');
        if (ind) ind.textContent = state.sortDir === 'asc' ? '↑' : '↓';
      } else {
        btn.classList.remove('is-sorted');
        if (ind) ind.textContent = '';
      }
    });
  }

  function buildFilterParams() {
    var params = new URLSearchParams();
    var q = el('search-input').value.trim();
    var dept = el('dept-filter').value;
    var status = el('status-filter').value;
    var archivedMode = el('archive-filter').value;

    if (q) params.set('q', q);
    var filters = [];
    if (dept) filters.push({ filterBy: 'department', operation: '=', value: dept });
    if (status) filters.push({ filterBy: 'status', operation: '=', value: status });
    if (archivedMode === 'archived') filters.push({ filterBy: 'archived', operation: '=', value: true });
    state.advancedFilters.forEach(function (f) { filters.push(f); });
    if (filters.length > 0) params.set('filterBy', JSON.stringify(filters));

    params.set('sortBy', state.sortBy);
    params.set('sortDir', state.sortDir);
    return params;
  }

  /* ---------------- CANDIDATE DIRECTORY ---------------- */
  function buildListQueryUrl() {
    var params = buildFilterParams();
    params.set('page', String(state.page));
    params.set('size', String(state.size));
    return '/api/v1/candidates?' + params.toString();
  }

  async function loadCandidates() {
    el('list-error').hidden = true;
    var tbody = el('candidate-tbody');
    tbody.innerHTML = '<tr><td colspan="9" class="text-center text-muted py-32px">Loading candidates...</td></tr>';

    try {
      var data = await apiFetch(buildListQueryUrl());
      state.candidates = data.items || [];
      state.totalPages = data.totalPages == null ? 1 : data.totalPages;
      state.totalElements = data.totalElements == null ? state.candidates.length : data.totalElements;
      el('candidate-count').textContent = String(state.totalElements);
      renderCandidateTable();
      renderPagination(data);
    } catch (e) {
      if (e.message === 'Unauthorized') return;
      el('list-error-text').textContent = e.message;
      el('list-error').hidden = false;
      tbody.innerHTML = '<tr><td colspan="9" class="text-center text-muted py-32px">Unable to load candidates.</td></tr>';
    }
  }

  function clearSelection() {
    state.selectedIds.clear();
    syncBulkBar();
    document.querySelectorAll('#candidate-tbody tr.is-selected').forEach(function (tr) {
      tr.classList.remove('is-selected');
    });
    document.querySelectorAll('#candidate-tbody input[data-select-id]').forEach(function (cb) {
      cb.checked = false;
    });
  }

  function syncBulkBar() {
    var showCols = isHrOrAdmin();
    var selectAllTh = el('select-all-th');
    if (selectAllTh) selectAllTh.hidden = !showCols;

    var bar = el('bulk-action-bar');
    if (!bar) return;
    var count = state.selectedIds.size;
    var showBar = showCols && count > 0;
    bar.hidden = !showBar;
    if (showBar) {
      el('bulk-selected-count').textContent = count + ' selected';
      var isArchivedView = el('archive-filter').value === 'archived';
      el('bulk-delete-btn').hidden = isArchivedView;
      el('bulk-restore-btn').hidden = !isArchivedView;
    }

    var selectAllCb = el('select-all-checkbox');
    if (selectAllCb) {
      var visibleIds = state.candidates.map(function (c) { return c.id; });
      var selectedVisible = visibleIds.filter(function (id) { return state.selectedIds.has(id); }).length;
      selectAllCb.disabled = visibleIds.length === 0;
      selectAllCb.checked = visibleIds.length > 0 && selectedVisible === visibleIds.length;
      selectAllCb.indeterminate = selectedVisible > 0 && selectedVisible < visibleIds.length;
    }
  }

  function renderCandidateTable() {
    var tbody = el('candidate-tbody');
    var showSelect = isHrOrAdmin();
    var colSpan = showSelect ? 10 : 9;
    var visibleSet = new Set(state.candidates.map(function (c) { return c.id; }));
    Array.from(state.selectedIds).forEach(function (id) {
      if (!visibleSet.has(id)) state.selectedIds.delete(id);
    });
    if (state.candidates.length === 0) {
      tbody.innerHTML = '<tr><td colspan="' + colSpan + '" class="text-center text-muted py-32px">No candidates match the current search or filters.</td></tr>';
      syncBulkBar();
      return;
    }

    tbody.innerHTML = state.candidates.map(function (c) {
      var fullName = escapeHtml(c.firstName + ' ' + c.lastName);
      var isSelected = showSelect && state.selectedIds.has(c.id);
      var archivedChip = c.archived
        ? ' <span class="app-badge bg-tertiary-container text-on-tertiary-container">Deleted</span>'
        : '';
      var deptText = c.currentDepartment
        ? '<span class="app-badge bg-surface-container text-muted border-1px border-outline-variant">' + escapeHtml(c.currentDepartment.name) + '</span>'
        : '<span class="text-muted fs-12px">Unassigned</span>';

      var skills = Array.isArray(c.skills) ? c.skills : [];
      var skillsHtml = skills.slice(0, 2).map(function (s) {
        return '<span class="app-badge bg-surface-container text-muted border-1px border-outline-variant">' + escapeHtml(s) + '</span>';
      }).join(' ');
      if (skills.length > 2) {
        skillsHtml += ' <span class="font-mono fs-12px text-muted">+' + (skills.length - 2) + '</span>';
      }
      if (!skillsHtml) skillsHtml = '<span class="text-muted fs-12px">—</span>';

      var editBtn = canWriteCandidate() && !c.archived
        ? '<button type="button" data-action="edit" data-id="' + c.id + '" class="app-btn app-btn-secondary app-btn-sm">Edit</button>'
        : '';
      var archiveBtn = isHrOrAdmin()
        ? (c.archived
          ? '<button type="button" data-action="restore" data-id="' + c.id + '" class="app-btn app-btn-soft app-btn-sm">Restore</button>'
          : '<button type="button" data-action="archive" data-id="' + c.id + '" class="app-btn app-btn-danger-outline app-btn-sm">Delete</button>')
        : '';

      var initials = escapeHtml(getInitials(c.firstName, c.lastName));
      var cachedPhotoUrl = c.hasPhoto ? state.thumbUrls[String(c.id)] : null;
      var avatarInner = cachedPhotoUrl
        ? '<img src="' + escapeHtml(cachedPhotoUrl) + '" alt="">'
        : initials;

      var avatarOpen = c.hasPhoto
        ? '<span class="app-avatar app-avatar-sm app-avatar-clickable" data-avatar-id="' + c.id + '" data-initials="' + initials + '" title="Click to view full photo" aria-hidden="true">'
        : '<span class="app-avatar app-avatar-sm" data-avatar-id="' + c.id + '" data-initials="' + initials + '" aria-hidden="true">';

      var selectCell = showSelect
        ? '<td class="col-select"><input type="checkbox" data-select-id="' + c.id + '" aria-label="Select ' + fullName + '" class="app-checkbox"' + (isSelected ? ' checked' : '') + '></td>'
        : '';
      var rowOpen = isSelected
        ? '<tr class="app-row-clickable is-selected" data-row-id="' + c.id + '">'
        : '<tr class="app-row-clickable" data-row-id="' + c.id + '">';

      return rowOpen +
        selectCell +
        '<td class="font-mono fs-12px text-muted tabular-nums whitespace-nowrap">' + formatCandidateId(c.id) + '</td>' +
        '<td>' +
          '<div class="d-flex items-center gap-12px">' +
            avatarOpen + avatarInner + '</span>' +
            '<div>' +
              '<div class="fw-600">' + fullName + archivedChip + '</div>' +
              '<div class="fs-12px text-muted">' + escapeHtml(c.email) + '</div>' +
            '</div>' +
          '</div>' +
        '</td>' +
        '<td>' +
          '<div>' + escapeHtml(c.currentTitle || '—') + '</div>' +
          '<div class="fs-12px text-muted">' + escapeHtml(c.currentCompany || '') + '</div>' +
        '</td>' +
        '<td class="font-mono fs-12px tabular-nums whitespace-nowrap">' + escapeHtml(c.yearsExperience) + ' yrs</td>' +
        '<td>' + deptText + '</td>' +
        '<td><div class="d-flex flex-wrap items-center gap-4px">' + skillsHtml + '</div></td>' +
        '<td><span class="app-badge ' + statusBadgeClass(c.status) + '">' + escapeHtml(STATUS_LABELS[c.status] || c.status) + '</span></td>' +
        '<td class="font-mono fs-12px text-muted tabular-nums whitespace-nowrap">' + formatDate(c.updatedAt) + '</td>' +
        '<td class="text-right">' +
          '<div class="d-inline-flex items-center justify-end gap-6px">' +
            editBtn + archiveBtn +
          '</div>' +
        '</td>' +
      '</tr>';
    }).join('');
    syncBulkBar();
    hydrateCandidatePhotos(state.candidates);
  }

  function renderPagination(pageData) {
    var currentPage = (pageData.page || 0) + 1;
    var totalPages = Math.max(pageData.totalPages || 0, 1);
    el('pagination-summary').textContent = 'Page ' + currentPage + ' of ' + totalPages + ' (' + (pageData.totalElements || 0) + ' total)';
    el('prev-page-btn').disabled = !!pageData.first;
    el('next-page-btn').disabled = !!pageData.last;
    var gotoInput = el('goto-page-input');
    if (gotoInput) {
      gotoInput.value = String(currentPage);
      gotoInput.max = String(totalPages);
      gotoInput.disabled = totalPages <= 1;
    }
    var gotoBtn = el('goto-page-btn');
    if (gotoBtn) gotoBtn.disabled = totalPages <= 1;
  }

  function jumpToPage() {
    var totalPages = Math.max(state.totalPages || 0, 1);
    var raw = el('goto-page-input').value.trim();
    var target = parseInt(raw, 10);
    if (isNaN(target) || target < 1 || target > totalPages) {
      showToast('Enter a page number between 1 and ' + totalPages + '.', 'error');
      el('goto-page-input').value = String(state.page + 1);
      return;
    }
    if (target - 1 === state.page) return;
    state.page = target - 1;
    loadCandidates();
  }

  /* ---------------- CANDIDATE DETAILS ---------------- */
  async function openCandidateDetails(id, includeArchived, opts) {
    var options = opts || {};
    showDetailsView(id, options.skipPush, options.replace);
    el('detail-name').textContent = 'Loading...';
    el('whereabouts-content').textContent = 'Loading...';
    el('compensation-content').textContent = 'Loading...';

    try {
      var candidate;
      try {
        candidate = await apiFetch('/api/v1/candidates/' + id + (includeArchived ? '?includeArchived=true' : ''));
      } catch (firstErr) {
        if (options.fallbackToArchived && !includeArchived && firstErr.status === 404) {
          candidate = await apiFetch('/api/v1/candidates/' + id + '?includeArchived=true');
        } else {
          throw firstErr;
        }
      }
      state.selectedCandidate = candidate;
      renderCandidateCoreDetails(candidate);

      var historyPromise = apiFetch('/api/v1/candidates/' + id + '/department-history')
        .then(function (h) {
          state.selectedHistory = h || [];
          renderDepartmentHistory(candidate, state.selectedHistory);
        })
        .catch(function () {
          state.selectedHistory = [];
          renderDepartmentHistory(candidate, []);
        });

      var wbPromise = canWriteCandidate()
        ? apiFetch('/api/v1/candidates/' + id + '/whereabouts')
            .then(function (w) {
              state.selectedWhereabouts = w;
              renderWhereabouts(w);
            })
            .catch(function (err) {
              state.selectedWhereabouts = null;
              el('whereabouts-content').textContent = err.status === 404 ? 'No whereabouts recorded.' : 'Unable to load whereabouts.';
            })
        : Promise.resolve().then(function () {
            state.selectedWhereabouts = null;
            el('whereabouts-content').textContent = 'Restricted to Recruiter / HR / Admin.';
          });

      var compPromise = isHrOrAdmin()
        ? apiFetch('/api/v1/candidates/' + id + '/compensation')
            .then(function (comp) {
              state.selectedCompensation = comp;
              renderCompensation(comp);
            })
            .catch(function (err) {
              state.selectedCompensation = null;
              el('compensation-content').textContent = err.status === 404 ? 'No compensation recorded.' : 'Unable to load compensation.';
            })
        : Promise.resolve().then(function () {
            state.selectedCompensation = null;
            el('compensation-content').textContent = 'Restricted to HR / Admin.';
          });

      await Promise.all([historyPromise, wbPromise, compPromise]);
    } catch (e) {
      if (e.message !== 'Unauthorized') showToast(e.message, 'error');
    }
  }

  function renderCandidateCoreDetails(c) {
    el('detail-name').textContent = c.firstName + ' ' + c.lastName;
    el('detail-id').textContent = formatCandidateId(c.id);
    var detailAvatar = el('detail-avatar');
    if (detailAvatar) {
      var initials = getInitials(c.firstName, c.lastName);
      var cachedUrl = c.hasPhoto ? state.photoUrls[String(c.id)] : null;
      renderAvatarContent(detailAvatar, cachedUrl, initials);
      if (c.hasPhoto && !cachedUrl) {
        ensureCandidatePhotoUrl(c.id, true).then(function (url) {
          if (url && state.selectedCandidate && String(state.selectedCandidate.id) === String(c.id)) {
            renderAvatarContent(el('detail-avatar'), url, initials);
          }
        });
      }
    }
    var detailPhotoErr = el('detail-photo-error');
    if (detailPhotoErr) {
      detailPhotoErr.textContent = '';
      detailPhotoErr.hidden = true;
    }
    var statusBadge = el('detail-status-badge');
    statusBadge.textContent = STATUS_LABELS[c.status] || c.status;
    statusBadge.className = 'app-badge ' + statusBadgeClass(c.status);
    el('detail-archived-badge').hidden = !c.archived;

    var subParts = [];
    if (c.currentTitle) subParts.push(c.currentTitle);
    if (c.currentCompany) subParts.push(c.currentCompany);
    subParts.push(c.email);
    el('detail-subtitle').textContent = subParts.join(' · ');

    el('side-title').textContent = c.currentTitle || '—';
    el('side-company').textContent = c.currentCompany || '—';
    el('side-experience').textContent = c.yearsExperience + ' yrs';
    el('side-phone').textContent = c.phone || '—';
    el('side-email').textContent = c.email;
    el('side-created').textContent = formatDate(c.createdAt);
    el('side-updated').textContent = formatDate(c.updatedAt);

    el('detail-notes').textContent = c.notes || 'No notes added.';
    var resumeLink = el('detail-resume-link');
    if (c.resumeUrl && /^https?:\/\//i.test(c.resumeUrl)) {
      resumeLink.href = c.resumeUrl;
      resumeLink.hidden = false;
    } else {
      resumeLink.hidden = true;
    }

    var editable = canWriteCandidate() && !c.archived;
    var skills = Array.isArray(c.skills) ? c.skills : [];
    el('detail-skills-count').textContent = skills.length + (skills.length === 1 ? ' skill' : ' skills');
    el('detail-skills-list').innerHTML = skills.length
      ? skills.map(function (s) {
          var removeBtn = editable
            ? ' <button type="button" data-remove-skill="' + escapeHtml(s) + '" aria-label="Remove ' + escapeHtml(s) + '" class="border-0 bg-transparent p-0 text-muted hover-primary fw-700 cursor-pointer">×</button>'
            : '';
          return '<span class="app-badge px-12px py-6px bg-surface-container text-surface border-1px border-outline-variant">' + escapeHtml(s) + removeBtn + '</span>';
        }).join('')
      : '<span class="fs-14px text-muted">No skills recorded.</span>';

    el('detail-skills-add-row').hidden = !editable;
    el('detail-edit-btn').hidden = !editable;
    el('detail-photo-input').disabled = !editable;
    var avatarTrigger = el('detail-avatar-trigger');
    var overlayIcon = el('detail-avatar-overlay-icon');
    var canClickAvatar = Boolean(c.hasPhoto || editable);
    if (avatarTrigger) {
      avatarTrigger.classList.toggle('is-editable', canClickAvatar);
      avatarTrigger.disabled = !canClickAvatar;
      avatarTrigger.title = c.hasPhoto
        ? 'Click to view full photo'
        : (editable ? 'Click to upload profile photo' : 'Candidate photo');
    }
    if (overlayIcon) {
      overlayIcon.textContent = c.hasPhoto ? 'zoom_in' : 'edit';
    }
    el('detail-avatar-overlay').hidden = !canClickAvatar;
    el('detail-photo-edit-badge').hidden = !editable;
    el('detail-photo-remove-btn').hidden = !(editable && c.hasPhoto);
    el('detail-status-select').hidden = !editable;
    el('detail-status-select').value = c.status;
    el('open-transfer-btn').hidden = !editable;
    el('open-whereabouts-btn').hidden = !canWriteCandidate();
    el('open-compensation-btn').hidden = !isHrOrAdmin();

    var archiveBtn = el('detail-archive-btn');
    var archiveIcon = el('detail-archive-icon');
    if (isHrOrAdmin()) {
      archiveBtn.hidden = false;
      el('detail-archive-label').textContent = c.archived ? 'Restore' : 'Delete';
      if (archiveIcon) archiveIcon.textContent = c.archived ? 'restore_from_trash' : 'delete';
      archiveBtn.className = c.archived ? 'app-btn app-btn-soft' : 'app-btn app-btn-danger-outline';
    } else {
      archiveBtn.hidden = true;
    }
  }

  function renderDepartmentHistory(candidate, history) {
    var current = history.find(function (h) { return h.current; });
    var previous = history.find(function (h) { return !h.current; });

    el('detail-curr-dept').textContent = current
      ? current.departmentName
      : (candidate.currentDepartment ? candidate.currentDepartment.name : 'Unassigned');
    el('detail-curr-tenure').textContent = current
      ? (formatDate(current.startDate) + ' – Present · Active assignment')
      : (candidate.currentDepartment ? 'Active assignment' : 'No department assigned');

    el('detail-prev-dept').textContent = previous ? previous.departmentName : 'None recorded';
    el('detail-prev-tenure').textContent = previous
      ? (formatDate(previous.startDate) + ' – ' + formatDate(previous.endDate))
      : 'No prior transfer on record';

    var wrap = el('dept-history-wrap');
    var tbody = el('dept-history-tbody');
    if (!history.length) {
      wrap.hidden = true;
      return;
    }
    wrap.hidden = false;
    tbody.innerHTML = history.map(function (h) {
      return '<tr>' +
        '<td class="fw-600">' + escapeHtml(h.departmentName) + ' <span class="font-mono fs-12px text-muted">(' + escapeHtml(h.departmentCode) + ')</span></td>' +
        '<td>' + escapeHtml(h.roleTitle || '—') + '</td>' +
        '<td class="font-mono fs-12px tabular-nums whitespace-nowrap">' + formatDate(h.startDate) + '</td>' +
        '<td class="font-mono fs-12px tabular-nums whitespace-nowrap">' + (h.current ? '<span class="app-badge bg-success-container text-on-success-container">Current</span>' : formatDate(h.endDate)) + '</td>' +
        '<td class="fs-12px text-muted">' + escapeHtml(h.notes || '—') + '</td>' +
      '</tr>';
    }).join('');
    syncBulkBar();
    hydrateCandidatePhotos(state.candidates);
  }

  function renderWhereabouts(w) {
    if (!w) {
      el('whereabouts-content').textContent = 'No whereabouts recorded.';
      return;
    }
    var loc = [w.city, w.state, w.country].filter(Boolean).join(', ') || '—';
    var html = '<dl>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Location</dt><dd>' + escapeHtml(loc) + '</dd></div>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Work mode</dt><dd><span class="app-badge bg-secondary-container text-on-secondary-container">' + escapeHtml(w.workMode || '—') + '</span></dd></div>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Preferred location</dt><dd>' + escapeHtml(w.preferredLocation || '—') + '</dd></div>';
    if (w.fullAddressRedacted) {
      html += '<div class="app-dl-row fs-12px text-muted">Street &amp; postal address redacted for your role.</div>';
    } else if (w.addressLine || w.postalCode) {
      html += '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Address</dt><dd>' + escapeHtml([w.addressLine, w.postalCode].filter(Boolean).join(' · ')) + '</dd></div>';
    }
    html += '</dl>';
    el('whereabouts-content').innerHTML = html;
  }

  function renderCompensation(comp) {
    if (!comp) {
      el('compensation-content').textContent = 'No compensation recorded.';
      return;
    }
    el('compensation-content').innerHTML = '<dl>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Current salary</dt><dd class="font-mono fs-12px tabular-nums">' + escapeHtml(formatMoney(comp.currentSalary, comp.currency)) + '</dd></div>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Expected salary</dt><dd class="font-mono fs-12px tabular-nums text-primary fw-500">' + escapeHtml(formatMoney(comp.expectedSalary, comp.currency)) + '</dd></div>' +
      '<div class="app-dl-row d-flex flex-col gap-2px"><dt class="fs-12px fw-600 text-muted">Notice period</dt><dd class="font-mono fs-12px tabular-nums">' + (comp.noticePeriodDays != null ? escapeHtml(comp.noticePeriodDays + ' days') : '—') + '</dd></div>' +
    '</dl>';
  }

  /* ---------------- CREATE / EDIT DRAWER ---------------- */
  function setPhotoError(id, message) {
    var errEl = el(id);
    if (!errEl) return;
    errEl.textContent = message || '';
    errEl.hidden = !message;
  }

  function openCandidateDrawer(candidate) {
    clearFormErrors(el('candidate-form'), el('candidate-form-error'));
    clearFormPhotoPreviewUrl();
    state.formPhotoFile = null;
    state.formPhotoRemoved = false;
    state.formHadExistingPhoto = Boolean(candidate && candidate.hasPhoto);
    setPhotoError('form-photo-error', '');
    el('candidate-form').reset();
    if (candidate) {
      el('drawer-title').textContent = 'Edit ' + candidate.firstName + ' ' + candidate.lastName;
      el('form-id').value = candidate.id;
      el('form-version').value = candidate.version != null ? candidate.version : '';
      el('form-first-name').value = candidate.firstName || '';
      el('form-last-name').value = candidate.lastName || '';
      el('form-email').value = candidate.email || '';
      applyPhoneValue(candidate.phone || '');
      el('form-experience').value = candidate.yearsExperience != null ? candidate.yearsExperience : 0;
      el('form-title').value = candidate.currentTitle || '';
      el('form-company').value = candidate.currentCompany || '';
      el('form-department').value = candidate.currentDepartment ? candidate.currentDepartment.code : '';
      el('form-status').value = candidate.status || 'NEW';
      el('form-skills').value = (candidate.skills || []).join(', ');
      el('form-resume-url').value = candidate.resumeUrl || '';
      el('form-notes').value = candidate.notes || '';
      updateFormPhotoPreview();
      if (candidate.hasPhoto && !state.photoUrls[String(candidate.id)]) {
        ensureCandidatePhotoUrl(candidate.id, true).then(function (url) {
          if (url && el('form-id').value === String(candidate.id) && !state.formPhotoFile && !state.formPhotoRemoved) {
            updateFormPhotoPreview();
          }
        });
      }
    } else {
      el('drawer-title').textContent = 'Add candidate';
      el('form-id').value = '';
      el('form-version').value = '';
      applyPhoneValue('');
      el('form-experience').value = '0';
      el('form-status').value = 'NEW';
      updateFormPhotoPreview();
    }
    el('candidate-drawer').showModal();
  }

  async function submitCandidateForm(e) {
    e.preventDefault();
    var form = el('candidate-form');
    var errBox = el('candidate-form-error');
    clearFormErrors(form, errBox);
    setPhotoError('form-photo-error', '');

    var id = el('form-id').value;
    var expRaw = el('form-experience').value;
    var skills = el('form-skills').value.split(',').map(function (s) { return s.trim(); }).filter(Boolean);
    var deptCode = el('form-department').value || null;
    var versionVal = el('form-version').value;

    var payload = {
      firstName: el('form-first-name').value.trim(),
      lastName: el('form-last-name').value.trim(),
      email: el('form-email').value.trim(),
      phone: buildPhoneValue(),
      currentTitle: el('form-title').value.trim() || null,
      currentCompany: el('form-company').value.trim() || null,
      yearsExperience: expRaw === '' ? 0 : Number(expRaw),
      status: el('form-status').value || null,
      currentDepartmentCode: deptCode,
      resumeUrl: el('form-resume-url').value.trim() || null,
      notes: el('form-notes').value.trim() || null,
      skills: skills,
      expectedVersion: versionVal !== '' ? Number(versionVal) : null
    };

    try {
      el('candidate-form-submit').disabled = true;
      var saved;
      var isUpdate = Boolean(id);
      if (isUpdate) {
        saved = await apiFetch('/api/v1/candidates/' + id, {
          method: 'PUT',
          body: JSON.stringify(payload)
        });
      } else {
        saved = await apiFetch('/api/v1/candidates', {
          method: 'POST',
          headers: { 'Idempotency-Key': uuid() },
          body: JSON.stringify(payload)
        });
      }

      if (state.formPhotoFile) {
        try {
          await uploadCandidatePhoto(saved.id, state.formPhotoFile);
          saved = Object.assign({}, saved, { hasPhoto: true });
        } catch (photoErr) {
          if (photoErr.message === 'Unauthorized') return;
          // Switch drawer to edit mode so retrying the photo won't create a duplicate candidate.
          el('form-id').value = saved.id;
          el('form-version').value = saved.version != null ? saved.version : '';
          el('drawer-title').textContent = 'Edit ' + saved.firstName + ' ' + saved.lastName;
          state.formHadExistingPhoto = Boolean(saved.hasPhoto);
          setPhotoError('form-photo-error', photoErr.message || 'Failed to upload profile photo.');
          if (!el('view-details').hidden && state.selectedCandidate && String(state.selectedCandidate.id) === String(saved.id)) {
            await openCandidateDetails(saved.id, saved.archived);
          } else {
            await loadCandidates();
          }
          showToast(isUpdate ? 'Details saved, but photo was rejected.' : 'Candidate created, but photo was rejected.', 'error');
          return;
        }
      } else if (state.formPhotoRemoved && state.formHadExistingPhoto) {
        await removeCandidatePhoto(saved.id);
        saved = Object.assign({}, saved, { hasPhoto: false });
      }

      showToast(isUpdate ? 'Candidate updated.' : 'Candidate created.', 'success');
      clearFormPhotoPreviewUrl();
      state.formPhotoFile = null;
      state.formPhotoRemoved = false;
      el('candidate-drawer').close();
      if (!el('view-details').hidden && state.selectedCandidate && String(state.selectedCandidate.id) === String(saved.id)) {
        await openCandidateDetails(saved.id, saved.archived);
      } else {
        await loadCandidates();
      }
    } catch (err) {
      if (err.message === 'Unauthorized') return;
      applyFormError(form, errBox, err, CANDIDATE_FIELD_MAP);
    } finally {
      el('candidate-form-submit').disabled = false;
    }
  }

  /* ---------------- CONFIRM ARCHIVE / RESTORE ---------------- */
  function openConfirm(title, body, label, danger, actionFn) {
    el('confirm-modal-title').textContent = title;
    el('confirm-modal-body').textContent = body;
    var btn = el('confirm-action-btn');
    btn.textContent = label;
    btn.className = danger ? 'app-btn app-btn-danger' : 'app-btn app-btn-primary';
    state.pendingConfirm = actionFn;
    el('confirm-modal').showModal();
  }

  async function archiveCandidate(c) {
    await apiFetch('/api/v1/candidates/' + c.id, { method: 'DELETE' });
    state.selectedIds.delete(c.id);
    showToast(c.firstName + ' ' + c.lastName + ' deleted.', 'success');
    if (!el('view-details').hidden) {
      showDirectoryView();
    }
    await loadCandidates();
  }

  async function bulkDeleteCandidates(ids) {
    var results = await Promise.allSettled(ids.map(function (id) {
      return apiFetch('/api/v1/candidates/' + id, { method: 'DELETE' });
    }));
    var ok = 0;
    var failed = 0;
    results.forEach(function (r, idx) {
      if (r.status === 'fulfilled') {
        ok++;
        state.selectedIds.delete(ids[idx]);
      } else {
        failed++;
      }
    });
    if (failed === 0) {
      showToast(ok + (ok === 1 ? ' candidate deleted.' : ' candidates deleted.'), 'success');
    } else {
      showToast('Deleted ' + ok + ', failed ' + failed + '.', 'error');
    }
    await loadCandidates();
  }

  async function bulkRestoreCandidates(ids) {
    var results = await Promise.allSettled(ids.map(function (id) {
      return apiFetch('/api/v1/candidates/' + id + '/restore', { method: 'POST' });
    }));
    var ok = 0;
    var failed = 0;
    results.forEach(function (r, idx) {
      if (r.status === 'fulfilled') {
        ok++;
        state.selectedIds.delete(ids[idx]);
      } else {
        failed++;
      }
    });
    if (failed === 0) {
      showToast(ok + (ok === 1 ? ' candidate restored.' : ' candidates restored.'), 'success');
    } else {
      showToast('Restored ' + ok + ', failed ' + failed + '.', 'error');
    }
    await loadCandidates();
  }

  async function downloadCsvWithParams(params, filename) {
    var res = await fetch('/api/v1/candidates/export?' + params.toString(), {
      headers: state.token ? { 'Authorization': 'Bearer ' + state.token } : {}
    });
    if (res.status === 401) {
      clearSession();
      showLoginView('Your session expired. Please sign in again.');
      return;
    }
    if (!res.ok) {
      var errText = await res.text();
      var errData = null;
      try { errData = JSON.parse(errText); } catch (e) {}
      throw new Error(formatApiError(errData, 'Export failed (' + res.status + ')'));
    }
    var blob = await res.blob();
    var url = URL.createObjectURL(blob);
    var a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
  }

  async function restoreCandidate(c) {
    await apiFetch('/api/v1/candidates/' + c.id + '/restore', { method: 'POST' });
    showToast(c.firstName + ' ' + c.lastName + ' restored.', 'success');
    if (!el('view-details').hidden) {
      await openCandidateDetails(c.id, false);
    } else {
      await loadCandidates();
    }
  }

  /* ---------------- CSV BULK IMPORT ---------------- */
  function stopCsvPolling() {
    if (state.csvPollTimer) {
      clearTimeout(state.csvPollTimer);
      state.csvPollTimer = null;
    }
  }

  async function pollImportJob(jobId) {
    try {
      var job = await apiFetch('/api/v1/candidates/imports/' + jobId);
      el('csv-job-id').textContent = '#' + job.id;
      var badge = el('csv-job-badge');
      badge.textContent = job.status;
      badge.className = 'app-badge ' + (
        job.status === 'COMPLETED' ? 'bg-success-container text-on-success-container' :
        job.status === 'FAILED' ? 'bg-error-container text-on-error-container' :
        job.status === 'COMPLETED_WITH_ERRORS' ? 'bg-warning-container text-on-warning-container' :
        'bg-secondary-container text-on-secondary-container'
      );

      var pct = job.totalRows > 0 ? Math.min(100, Math.round((job.processedRows / job.totalRows) * 100)) : 0;
      el('csv-progress-bar').style.width = pct + '%';
      el('csv-total').textContent = String(job.totalRows || 0);
      el('csv-processed').textContent = String(job.processedRows || 0);
      el('csv-succeeded').textContent = String(job.succeededRows || 0);
      el('csv-failed').textContent = String(job.failedRows || 0);

      if (job.status === 'PENDING' || job.status === 'PROCESSING') {
        state.csvPollTimer = setTimeout(function () { pollImportJob(jobId); }, 1000);
        return;
      }

      if (job.status === 'COMPLETED') {
        showToast('Import complete: ' + job.succeededRows + ' candidates added.', 'success');
      } else if (job.status === 'COMPLETED_WITH_ERRORS') {
        showToast('Import finished: ' + job.succeededRows + ' added, ' + job.failedRows + ' failed.', 'error');
      } else if (job.status === 'FAILED') {
        showToast(job.errorMessage || 'Import job failed.', 'error');
      }

      if (job.failedRows > 0) {
        var errs = await apiFetch('/api/v1/candidates/imports/' + jobId + '/errors?page=0&size=20');
        var rows = errs.items || [];
        if (rows.length > 0) {
          el('csv-errors-tbody').innerHTML = rows.map(function (r) {
            return '<tr>' +
              '<td class="font-mono fs-12px">' + escapeHtml(r.rowNumber) + '</td>' +
              '<td class="fs-12px">' + escapeHtml(r.email || '—') + '</td>' +
              '<td class="fs-12px text-error">' + escapeHtml(r.errorMessage) + '</td>' +
            '</tr>';
          }).join('');
          el('csv-errors-wrap').hidden = false;
        }
      }
      await loadCandidates();
    } catch (e) {
      if (e.message !== 'Unauthorized') {
        el('csv-error').textContent = e.message;
        el('csv-error').hidden = false;
        showToast(e.message, 'error');
      }
    }
  }

  /* ---------------- EVENT BINDINGS ---------------- */
  function bindEvents() {
    // Login form
    document.querySelectorAll('.demo-fill-btn').forEach(function (btn) {
      btn.addEventListener('click', function () {
        el('login-username').value = btn.getAttribute('data-fill-user');
        el('login-password').value = btn.getAttribute('data-fill-pass');
        el('login-error').hidden = true;
      });
    });

    el('toggle-password').addEventListener('click', function () {
      var input = el('login-password');
      var isPass = input.type === 'password';
      input.type = isPass ? 'text' : 'password';
      el('toggle-password-icon').textContent = isPass ? 'visibility_off' : 'visibility';
    });

    el('login-form').addEventListener('submit', async function (e) {
      e.preventDefault();
      var errBox = el('login-error');
      errBox.hidden = true;
      var username = el('login-username').value.trim();
      var password = el('login-password').value;
      if (!username || !password) {
        el('login-error-text').textContent = 'Please enter both username and password.';
        errBox.hidden = false;
        return;
      }
      el('login-submit').disabled = true;
      el('login-submit-label').textContent = 'Signing in...';
      try {
        var res = await apiFetch('/api/v1/auth/token', {
          method: 'POST',
          body: JSON.stringify({ username: username, password: password })
        });
        state.token = res.accessToken;
        state.username = res.username || username;
        state.roles = Array.isArray(res.roles) ? res.roles : [];
        saveSession();
        var nextPath = state.pendingRoute || LIST_ROUTE;
        state.pendingRoute = null;
        navigateTo(nextPath, true);
        await Promise.all([loadDepartments(), loadSkillsCatalog(), applyCurrentRoute(true)]);
      } catch (err) {
        el('login-error-text').textContent = err.message || 'Invalid credentials.';
        errBox.hidden = false;
      } finally {
        el('login-submit').disabled = false;
        el('login-submit-label').textContent = 'Sign in';
      }
    });

    // Navigation & sign out
    el('sign-out-btn').addEventListener('click', function () {
      clearSession();
      state.pendingRoute = null;
      navigateTo('/', true);
      showLoginView();
    });
    el('brand-home').addEventListener('click', function (e) {
      e.preventDefault();
      showDirectoryView();
      loadCandidates();
    });
    el('back-to-list-btn').addEventListener('click', function () {
      showDirectoryView();
      loadCandidates();
    });
    window.addEventListener('popstate', function () {
      if (!state.token) {
        showLoginView();
        return;
      }
      applyCurrentRoute(true);
    });

    // Search, filters, pagination
    el('search-input').addEventListener('input', function () {
      clearTimeout(state.searchTimer);
      state.searchTimer = setTimeout(function () {
        state.page = 0;
        loadCandidates();
      }, 250);
    });
    el('dept-filter').addEventListener('change', function () { state.page = 0; loadCandidates(); });
    el('status-filter').addEventListener('change', function () { state.page = 0; loadCandidates(); });
    el('archive-filter').addEventListener('change', function () { state.page = 0; loadCandidates(); });
    el('sort-by-select').addEventListener('change', function () {
      state.sortBy = el('sort-by-select').value;
      state.page = 0;
      syncSortUi();
      loadCandidates();
    });
    el('sort-dir-btn').addEventListener('click', function () {
      state.sortDir = state.sortDir === 'asc' ? 'desc' : 'asc';
      state.page = 0;
      syncSortUi();
      loadCandidates();
    });
    document.querySelectorAll('.app-sort-btn').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var field = btn.getAttribute('data-sort');
        if (state.sortBy === field) {
          state.sortDir = state.sortDir === 'asc' ? 'desc' : 'asc';
        } else {
          state.sortBy = field;
          state.sortDir = (field === 'updatedAt' || field === 'createdAt' || field === 'yearsExperience') ? 'desc' : 'asc';
        }
        state.page = 0;
        syncSortUi();
        loadCandidates();
      });
    });
    el('toggle-filters-btn').addEventListener('click', function () {
      el('advanced-filters-panel').hidden = !el('advanced-filters-panel').hidden;
    });
    el('adv-field').addEventListener('change', updateAdvPlaceholder);
    el('add-filter-btn').addEventListener('click', function () {
      var field = el('adv-field').value;
      var op = el('adv-op').value;
      var raw = el('adv-value').value.trim();
      if (!raw) {
        showToast('Enter a value for the filter.', 'error');
        return;
      }
      var value = coerceFilterValue(field, op, raw);
      if (op === 'in' && (!Array.isArray(value) || value.length === 0)) {
        showToast('Enter one or more comma-separated values.', 'error');
        return;
      }
      state.advancedFilters.push({ filterBy: field, operation: op, value: value });
      el('adv-value').value = '';
      state.page = 0;
      renderFilterChips();
      loadCandidates();
    });
    el('adv-value').addEventListener('keydown', function (e) {
      if (e.key === 'Enter') {
        e.preventDefault();
        el('add-filter-btn').click();
      }
    });
    el('active-filter-chips').addEventListener('click', function (e) {
      var rm = e.target.closest('button[data-remove-filter]');
      if (!rm) return;
      var idx = Number(rm.getAttribute('data-remove-filter'));
      state.advancedFilters.splice(idx, 1);
      state.page = 0;
      renderFilterChips();
      loadCandidates();
    });
    el('clear-filters-btn').addEventListener('click', function () {
      el('search-input').value = '';
      el('dept-filter').value = '';
      el('status-filter').value = '';
      el('archive-filter').value = 'active';
      state.advancedFilters = [];
      state.sortBy = 'updatedAt';
      state.sortDir = 'desc';
      state.page = 0;
      renderFilterChips();
      syncSortUi();
      loadCandidates();
    });
    el('page-size-select').addEventListener('change', function () {
      state.size = Number(el('page-size-select').value) || 20;
      state.page = 0;
      loadCandidates();
    });
    el('prev-page-btn').addEventListener('click', function () {
      if (state.page > 0) { state.page -= 1; loadCandidates(); }
    });
    el('next-page-btn').addEventListener('click', function () {
      state.page += 1;
      loadCandidates();
    });
    el('goto-page-btn').addEventListener('click', jumpToPage);
    el('goto-page-input').addEventListener('keydown', function (e) {
      if (e.key === 'Enter') {
        e.preventDefault();
        jumpToPage();
      }
    });
    el('list-retry-btn').addEventListener('click', loadCandidates);

    el('select-all-checkbox').addEventListener('change', function (e) {
      var checked = e.target.checked;
      state.candidates.forEach(function (c) {
        if (checked) state.selectedIds.add(c.id);
        else state.selectedIds.delete(c.id);
      });
      document.querySelectorAll('#candidate-tbody input[data-select-id]').forEach(function (cb) {
        cb.checked = checked;
        var row = cb.closest('tr');
        if (row) row.classList.toggle('is-selected', checked);
      });
      syncBulkBar();
    });

    el('bulk-clear-btn').addEventListener('click', clearSelection);

    el('bulk-delete-btn').addEventListener('click', function () {
      var ids = Array.from(state.selectedIds);
      if (ids.length === 0) return;
      openConfirm(
        'Delete ' + ids.length + (ids.length === 1 ? ' candidate?' : ' candidates?'),
        'Delete the selected ' + ids.length + (ids.length === 1 ? ' record' : ' records') + '? Deleted candidates are hidden from active searches and can be restored by HR / Admin.',
        'Delete',
        true,
        function () { return bulkDeleteCandidates(ids); }
      );
    });

    el('bulk-restore-btn').addEventListener('click', function () {
      var ids = Array.from(state.selectedIds);
      if (ids.length === 0) return;
      openConfirm(
        'Restore ' + ids.length + (ids.length === 1 ? ' candidate?' : ' candidates?'),
        'Restore the selected ' + ids.length + (ids.length === 1 ? ' record' : ' records') + ' back to the active directory?',
        'Restore',
        false,
        function () { return bulkRestoreCandidates(ids); }
      );
    });

    el('bulk-export-btn').addEventListener('click', function () {
      var ids = Array.from(state.selectedIds);
      if (ids.length === 0) return;
      openConfirm(
        'Export ' + ids.length + ' selected as CSV?',
        'This will download the ' + ids.length + ' selected candidate record(s) as a UTF-8 CSV file. The exported file may contain candidate contact details.',
        'Download CSV',
        false,
        async function () {
          var btn = el('bulk-export-btn');
          btn.disabled = true;
          try {
            var filters = [{ filterBy: 'id', operation: 'IN', value: ids }];
            if (el('archive-filter').value === 'archived') {
              filters.push({ filterBy: 'archived', operation: '=', value: true });
            }
            var params = new URLSearchParams();
            params.set('filterBy', JSON.stringify(filters));
            params.set('sortBy', state.sortBy);
            params.set('sortDir', state.sortDir);
            await downloadCsvWithParams(params, 'candidates-selected-' + new Date().toISOString().slice(0, 10) + '.csv');
            showToast('Exported ' + ids.length + ' selected candidate(s).', 'success');
          } finally {
            btn.disabled = false;
          }
        }
      );
    });

    // Table actions
    el('candidate-tbody').addEventListener('click', function (e) {
      var cb = e.target.closest('input[data-select-id]');
      if (cb) {
        var selectId = Number(cb.getAttribute('data-select-id'));
        if (cb.checked) state.selectedIds.add(selectId);
        else state.selectedIds.delete(selectId);
        var row = cb.closest('tr');
        if (row) row.classList.toggle('is-selected', cb.checked);
        syncBulkBar();
        return;
      }
      if (e.target.closest('td.col-select')) {
        return;
      }
      var avatar = e.target.closest('[data-avatar-id]');
      if (avatar) {
        var avatarCandId = Number(avatar.getAttribute('data-avatar-id'));
        var avatarCand = state.candidates.find(function (c) { return c.id === avatarCandId; });
        if (avatarCand && avatarCand.hasPhoto) {
          openPhotoViewerForCandidate(avatarCand);
          return;
        }
      }
      var btn = e.target.closest('button[data-action]');
      if (!btn) {
        var tr = e.target.closest('tr[data-row-id]');
        if (!tr) return;
        // Let users drag-select text inside rows without accidentally navigating.
        var sel = window.getSelection && window.getSelection();
        if (sel && sel.toString().length > 0) return;
        var rowId = Number(tr.getAttribute('data-row-id'));
        var rowCandidate = state.candidates.find(function (c) { return c.id === rowId; });
        if (rowCandidate) {
          openCandidateDetails(rowCandidate.id, rowCandidate.archived);
        }
        return;
      }
      var action = btn.getAttribute('data-action');
      var id = Number(btn.getAttribute('data-id'));
      var candidate = state.candidates.find(function (c) { return c.id === id; });
      if (!candidate) return;

      if (action === 'edit') {
        openCandidateDrawer(candidate);
      } else if (action === 'archive') {
        openConfirm(
          'Delete candidate?',
          'Delete ' + candidate.firstName + ' ' + candidate.lastName + ' (' + formatCandidateId(candidate.id) + ')? Deleted candidates are hidden from active searches and can be restored by HR / Admin.',
          'Delete',
          true,
          function () { return archiveCandidate(candidate); }
        );
      } else if (action === 'restore') {
        openConfirm(
          'Restore candidate?',
          'Restore ' + candidate.firstName + ' ' + candidate.lastName + ' (' + formatCandidateId(candidate.id) + ') back to the active directory?',
          'Restore',
          false,
          function () { return restoreCandidate(candidate); }
        );
      }
    });

    // Directory & Detail actions
    el('open-add-btn').addEventListener('click', function () { openCandidateDrawer(null); });
    populatePhoneCountrySelect();
    el('form-phone-country').addEventListener('change', function () {
      updatePhonePlaceholder();
      clearInputError(el('form-phone'));
    });
    el('form-first-name').addEventListener('input', updateFormPhotoPreview);
    el('form-last-name').addEventListener('input', updateFormPhotoPreview);
    el('form-photo-input').addEventListener('change', function (e) {
      var file = e.target.files[0];
      setPhotoError('form-photo-error', '');
      if (!file) return;
      clearFormPhotoPreviewUrl();
      state.formPhotoFile = file;
      state.formPhotoRemoved = false;
      state.formPhotoPreviewUrl = URL.createObjectURL(file);
      updateFormPhotoPreview();
    });
    el('form-photo-remove-btn').addEventListener('click', function () {
      setPhotoError('form-photo-error', '');
      clearFormPhotoPreviewUrl();
      el('form-photo-input').value = '';
      state.formPhotoFile = null;
      state.formPhotoRemoved = true;
      updateFormPhotoPreview();
    });
    el('detail-avatar-trigger').addEventListener('click', function () {
      var c = state.selectedCandidate;
      if (!c) return;
      if (c.hasPhoto) {
        openPhotoViewerForCandidate(c);
      } else if (canWriteCandidate() && !c.archived) {
        el('detail-photo-input').click();
      }
    });
    el('form-photo-preview').addEventListener('click', function () {
      var title = (el('form-first-name').value.trim() + ' ' + el('form-last-name').value.trim()).trim() || 'Profile photo';
      if (state.formPhotoPreviewUrl) {
        openPhotoViewerFromUrl(title, state.formPhotoPreviewUrl);
        return;
      }
      var editId = el('form-id').value;
      if (!state.formPhotoRemoved && editId && state.formHadExistingPhoto) {
        openPhotoViewerForCandidate({ id: Number(editId), firstName: el('form-first-name').value, lastName: el('form-last-name').value, hasPhoto: true });
      }
    });
    el('photo-viewer-modal').addEventListener('click', function (e) {
      if (e.target === el('photo-viewer-modal')) {
        el('photo-viewer-modal').close();
      }
    });
    el('detail-photo-input').addEventListener('change', async function (e) {
      var file = e.target.files[0];
      e.target.value = '';
      if (!file || !state.selectedCandidate) return;
      var errEl = el('detail-photo-error');
      errEl.textContent = '';
      errEl.hidden = true;
      try {
        await uploadCandidatePhoto(state.selectedCandidate.id, file);
        state.selectedCandidate = Object.assign({}, state.selectedCandidate, { hasPhoto: true });
        renderCandidateCoreDetails(state.selectedCandidate);
        showToast('Profile photo updated.', 'success');
      } catch (err) {
        if (err.message === 'Unauthorized') return;
        errEl.textContent = err.message || 'Unable to upload profile photo.';
        errEl.hidden = false;
      }
    });
    el('detail-photo-remove-btn').addEventListener('click', async function () {
      if (!state.selectedCandidate) return;
      var errEl = el('detail-photo-error');
      errEl.textContent = '';
      errEl.hidden = true;
      try {
        await removeCandidatePhoto(state.selectedCandidate.id);
        state.selectedCandidate = Object.assign({}, state.selectedCandidate, { hasPhoto: false });
        renderCandidateCoreDetails(state.selectedCandidate);
        showToast('Profile photo removed.', 'success');
      } catch (err) {
        if (err.message === 'Unauthorized') return;
        errEl.textContent = err.message || 'Unable to remove profile photo.';
        errEl.hidden = false;
      }
    });
    el('candidate-form').addEventListener('submit', submitCandidateForm);
    wireFieldErrorClear(el('candidate-form'));
    wireFieldErrorClear(el('whereabouts-form'));
    wireFieldErrorClear(el('compensation-form'));
    wireFieldErrorClear(el('transfer-form'));

    async function updateCandidateSkills(nextSkills, successMessage) {
      var c = state.selectedCandidate;
      if (!c) return;
      var payload = {
        firstName: c.firstName,
        lastName: c.lastName,
        email: c.email,
        phone: c.phone || null,
        currentTitle: c.currentTitle || null,
        currentCompany: c.currentCompany || null,
        yearsExperience: c.yearsExperience != null ? c.yearsExperience : 0,
        status: c.status || 'NEW',
        currentDepartmentCode: c.currentDepartment ? c.currentDepartment.code : null,
        resumeUrl: c.resumeUrl || null,
        notes: c.notes || null,
        skills: nextSkills,
        expectedVersion: c.version != null ? c.version : null
      };
      var updated = await apiFetch('/api/v1/candidates/' + c.id, {
        method: 'PUT',
        body: JSON.stringify(payload)
      });
      state.selectedCandidate = updated;
      renderCandidateCoreDetails(updated);
      loadSkillsCatalog();
      showToast(successMessage, 'success');
    }

    el('detail-add-skill-btn').addEventListener('click', async function () {
      var c = state.selectedCandidate;
      if (!c) return;
      var input = el('detail-skill-input');
      var toAdd = input.value.split(',').map(function (s) { return s.trim(); }).filter(Boolean);
      if (toAdd.length === 0) {
        showToast('Enter at least one skill name.', 'error');
        return;
      }
      var current = Array.isArray(c.skills) ? c.skills.slice() : [];
      var existingLower = new Set(current.map(function (s) { return s.toLowerCase(); }));
      var added = 0;
      toAdd.forEach(function (s) {
        if (!existingLower.has(s.toLowerCase())) {
          current.push(s);
          existingLower.add(s.toLowerCase());
          added++;
        }
      });
      if (added === 0) {
        showToast('Skill already added.', 'error');
        return;
      }
      if (current.length > 30) {
        showToast('A candidate may have at most 30 skills.', 'error');
        return;
      }
      var btn = el('detail-add-skill-btn');
      btn.disabled = true;
      try {
        await updateCandidateSkills(current, added === 1 ? 'Skill added.' : added + ' skills added.');
        input.value = '';
      } catch (err) {
        if (err.message !== 'Unauthorized') showToast(err.message, 'error');
      } finally {
        btn.disabled = false;
      }
    });

    el('detail-skill-input').addEventListener('keydown', function (e) {
      if (e.key === 'Enter') {
        e.preventDefault();
        el('detail-add-skill-btn').click();
      }
    });

    el('detail-skills-list').addEventListener('click', async function (e) {
      var rm = e.target.closest('button[data-remove-skill]');
      if (!rm || !state.selectedCandidate) return;
      var target = rm.getAttribute('data-remove-skill');
      var current = Array.isArray(state.selectedCandidate.skills) ? state.selectedCandidate.skills : [];
      var next = current.filter(function (s) { return s !== target; });
      try {
        await updateCandidateSkills(next, 'Removed skill "' + target + '".');
      } catch (err) {
        if (err.message !== 'Unauthorized') showToast(err.message, 'error');
      }
    });

    el('detail-edit-btn').addEventListener('click', function () {
      if (state.selectedCandidate) openCandidateDrawer(state.selectedCandidate);
    });
    el('detail-status-select').addEventListener('change', async function () {
      if (!state.selectedCandidate) return;
      var nextStatus = el('detail-status-select').value;
      try {
        var updated = await apiFetch('/api/v1/candidates/' + state.selectedCandidate.id + '/status', {
          method: 'PATCH',
          body: JSON.stringify({ status: nextStatus, expectedVersion: state.selectedCandidate.version })
        });
        state.selectedCandidate = updated;
        renderCandidateCoreDetails(updated);
        showToast('Status updated to ' + (STATUS_LABELS[nextStatus] || nextStatus) + '.', 'success');
      } catch (err) {
        if (err.message !== 'Unauthorized') {
          showToast(err.message, 'error');
          el('detail-status-select').value = state.selectedCandidate.status;
        }
      }
    });
    el('detail-archive-btn').addEventListener('click', function () {
      var c = state.selectedCandidate;
      if (!c) return;
      if (c.archived) {
        openConfirm('Restore candidate?', 'Restore ' + c.firstName + ' ' + c.lastName + ' to the active directory?', 'Restore', false, function () { return restoreCandidate(c); });
      } else {
        openConfirm('Delete candidate?', 'Delete ' + c.firstName + ' ' + c.lastName + '? Deleted candidates can be restored later by HR / Admin.', 'Delete', true, function () { return archiveCandidate(c); });
      }
    });

    // Confirm modal execute
    el('confirm-action-btn').addEventListener('click', async function () {
      var fn = state.pendingConfirm;
      state.pendingConfirm = null;
      el('confirm-modal').close();
      if (!fn) return;
      try {
        await fn();
      } catch (err) {
        if (err.message !== 'Unauthorized') showToast(err.message, 'error');
      }
    });

    // Whereabouts modal
    el('open-whereabouts-btn').addEventListener('click', function () {
      var w = state.selectedWhereabouts || {};
      clearFormErrors(el('whereabouts-form'), el('whereabouts-form-error'));
      el('wb-city').value = w.city || '';
      el('wb-country').value = w.country || '';
      el('wb-mode').value = w.workMode || 'HYBRID';
      el('wb-preferred').value = w.preferredLocation || '';
      el('wb-address').value = w.addressLine || '';
      el('wb-state').value = w.state || '';
      el('wb-postal').value = w.postalCode || '';
      el('wb-private-fields').hidden = !isHrOrAdmin();
      el('whereabouts-modal').showModal();
    });
    el('whereabouts-form').addEventListener('submit', async function (e) {
      e.preventDefault();
      if (!state.selectedCandidate) return;
      clearFormErrors(el('whereabouts-form'), el('whereabouts-form-error'));
      var payload = {
        city: el('wb-city').value.trim() || null,
        country: el('wb-country').value.trim() || null,
        workMode: el('wb-mode').value,
        preferredLocation: el('wb-preferred').value.trim() || null
      };
      if (isHrOrAdmin()) {
        payload.addressLine = el('wb-address').value.trim() || null;
        payload.state = el('wb-state').value.trim() || null;
        payload.postalCode = el('wb-postal').value.trim() || null;
      }
      try {
        var saved = await apiFetch('/api/v1/candidates/' + state.selectedCandidate.id + '/whereabouts', {
          method: 'PUT',
          body: JSON.stringify(payload)
        });
        state.selectedWhereabouts = saved;
        renderWhereabouts(saved);
        el('whereabouts-modal').close();
        showToast('Whereabouts updated.', 'success');
      } catch (err) {
        if (err.message === 'Unauthorized') return;
        applyFormError(el('whereabouts-form'), el('whereabouts-form-error'), err, WHEREABOUTS_FIELD_MAP);
      }
    });

    // Compensation modal
    el('open-compensation-btn').addEventListener('click', function () {
      var comp = state.selectedCompensation || {};
      clearFormErrors(el('compensation-form'), el('comp-form-error'));
      el('comp-current').value = comp.currentSalary != null ? comp.currentSalary : '';
      el('comp-expected').value = comp.expectedSalary != null ? comp.expectedSalary : '';
      el('comp-currency').value = comp.currency || 'INR';
      el('comp-notice').value = comp.noticePeriodDays != null ? comp.noticePeriodDays : '';
      el('compensation-modal').showModal();
    });
    el('compensation-form').addEventListener('submit', async function (e) {
      e.preventDefault();
      if (!state.selectedCandidate) return;
      clearFormErrors(el('compensation-form'), el('comp-form-error'));
      var payload = {
        currentSalary: el('comp-current').value === '' ? null : Number(el('comp-current').value),
        expectedSalary: el('comp-expected').value === '' ? null : Number(el('comp-expected').value),
        currency: el('comp-currency').value.trim().toUpperCase() || 'INR',
        noticePeriodDays: el('comp-notice').value === '' ? null : Number(el('comp-notice').value)
      };
      try {
        var saved = await apiFetch('/api/v1/candidates/' + state.selectedCandidate.id + '/compensation', {
          method: 'PUT',
          body: JSON.stringify(payload)
        });
        state.selectedCompensation = saved;
        renderCompensation(saved);
        el('compensation-modal').close();
        showToast('Compensation updated.', 'success');
      } catch (err) {
        if (err.message === 'Unauthorized') return;
        applyFormError(el('compensation-form'), el('comp-form-error'), err, COMPENSATION_FIELD_MAP);
      }
    });

    // Department transfer modal
    el('open-transfer-btn').addEventListener('click', function () {
      clearFormErrors(el('transfer-form'), el('transfer-form-error'));
      el('transfer-form').reset();
      if (state.selectedCandidate && state.selectedCandidate.currentTitle) {
        el('tr-role-title').value = state.selectedCandidate.currentTitle;
      }
      el('tr-date').value = new Date().toISOString().slice(0, 10);
      el('transfer-modal').showModal();
    });
    el('transfer-form').addEventListener('submit', async function (e) {
      e.preventDefault();
      if (!state.selectedCandidate) return;
      clearFormErrors(el('transfer-form'), el('transfer-form-error'));
      var payload = {
        departmentCode: el('tr-department').value,
        roleTitle: el('tr-role-title').value.trim() || null,
        effectiveDate: el('tr-date').value || null,
        notes: el('tr-notes').value.trim() || null
      };
      try {
        await apiFetch('/api/v1/candidates/' + state.selectedCandidate.id + '/department-transfers', {
          method: 'POST',
          body: JSON.stringify(payload)
        });
        el('transfer-modal').close();
        showToast('Department transfer recorded.', 'success');
        await openCandidateDetails(state.selectedCandidate.id, state.selectedCandidate.archived);
      } catch (err) {
        if (err.message === 'Unauthorized') return;
        applyFormError(el('transfer-form'), el('transfer-form-error'), err, TRANSFER_FIELD_MAP);
      }
    });

    // CSV export (shows confirmation alert before downloading)
    el('export-csv-btn').addEventListener('click', function () {
      var q = el('search-input').value.trim();
      var dept = el('dept-filter').value;
      var status = el('status-filter').value;
      var archivedMode = el('archive-filter').value;

      var scopeParts = [];
      if (q) scopeParts.push('search "' + q + '"');
      if (dept) scopeParts.push('department ' + dept);
      if (status) scopeParts.push('status ' + (STATUS_LABELS[status] || status));
      if (archivedMode === 'archived') scopeParts.push('archived only');
      if (state.advancedFilters.length > 0) scopeParts.push(state.advancedFilters.length + ' extra filter(s)');
      var scopeText = scopeParts.length
        ? 'matching ' + scopeParts.join(', ')
        : 'all active candidates';
      var countText = state.totalElements + (state.totalElements === 1 ? ' record' : ' records');

      openConfirm(
        'Export candidates as CSV?',
        'This will download ' + countText + ' (' + scopeText + ') as a UTF-8 CSV file. The exported file may contain candidate contact details.',
        'Download CSV',
        false,
        async function () {
          var btn = el('export-csv-btn');
          btn.disabled = true;
          try {
            var params = buildFilterParams();
            await downloadCsvWithParams(params, 'candidates-' + new Date().toISOString().slice(0, 10) + '.csv');
            showToast('Candidates exported to CSV.', 'success');
          } finally {
            btn.disabled = false;
          }
        }
      );
    });

    // CSV modal
    el('open-csv-btn').addEventListener('click', function () {
      stopCsvPolling();
      state.csvFile = null;
      el('csv-file-input').value = '';
      el('csv-selected-name').textContent = '';
      el('csv-error').hidden = true;
      el('csv-job-status').hidden = true;
      el('csv-errors-wrap').hidden = true;
      el('csv-upload-btn').disabled = true;
      el('csv-modal').showModal();
    });
    el('csv-file-input').addEventListener('change', function (e) {
      var file = e.target.files[0];
      state.csvFile = file || null;
      el('csv-selected-name').textContent = file ? (file.name + ' (' + Math.ceil(file.size / 1024) + ' KB)') : '';
      el('csv-upload-btn').disabled = !file;
      el('csv-error').hidden = true;
    });
    el('csv-upload-btn').addEventListener('click', async function () {
      if (!state.csvFile) return;
      el('csv-error').hidden = true;
      el('csv-errors-wrap').hidden = true;
      el('csv-upload-btn').disabled = true;
      try {
        var fd = new FormData();
        fd.append('file', state.csvFile);
        var job = await apiFetch('/api/v1/candidates/imports', {
          method: 'POST',
          body: fd
        });
        el('csv-job-status').hidden = false;
        pollImportJob(job.id);
      } catch (err) {
        if (err.message !== 'Unauthorized') {
          el('csv-error').textContent = err.message;
          el('csv-error').hidden = false;
          showToast(err.message, 'error');
        }
        el('csv-upload-btn').disabled = false;
      }
    });

    // Generic dialog close buttons
    document.querySelectorAll('[data-close-dialog]').forEach(function (btn) {
      btn.addEventListener('click', function () {
        var id = btn.getAttribute('data-close-dialog');
        if (id === 'csv-modal') stopCsvPolling();
        var dlg = el(id);
        if (dlg && dlg.open) dlg.close();
      });
    });
  }

  /* ---------------- BOOT ---------------- */
  bindEvents();
  renderFilterChips();
  syncSortUi();
  if (restoreSession()) {
    Promise.all([loadDepartments(), loadSkillsCatalog(), applyCurrentRoute(true)]);
  } else {
    var initialRoute = parseRoute(window.location.pathname);
    state.pendingRoute = initialRoute.view === 'details' ? detailsRoute(initialRoute.id) : LIST_ROUTE;
    showLoginView();
  }
})();
