// CarBeam Web Client i18n — 9 languages: en, es, fr, de, it, pt, nl, no (nb), zh
(function () {
  const DICTS = {
    en: {
      standby: 'STANDBY',
      live: 'LIVE',
      btn_install: '⬇ Install',
      btn_favorites: '★ Favorites',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Settings',
      btn_retry: 'Retry',
      btn_unpair: 'Switch phone',
      btn_pair: 'Pair',
      pair_title: 'Pair CarBeam',
      pair_desc: 'On your phone open <strong>CarBeam → Settings → Pair Browser</strong> and enter the temporary code:',
      pair_hint: 'Direct local P2P connection over your phone Wi-Fi Hotspot.',
      pair_invalid: 'Invalid or expired code',
      pair_net_err: 'Could not reach the pairing server',
      splash_connecting: 'Connecting over local P2P...',
      splash_hint: 'Make sure you are connected to your phone Wi-Fi Hotspot with CarBeam projecting.',
      status_waiting_phone: 'Waiting for phone response...',
      status_adjusting: 'Adjusting display...',
      status_waiting_video: 'P2P connected. Waiting for phone image...',
      status_interrupted: 'Connection interrupted. Reconnecting...',
      status_lan_fallback: 'Direct LAN unavailable. Trying relay...',
      status_disconnected_other: 'Session disconnected (may be active on another device). Tap Retry to connect here.',
      audio_on_browser: 'Audio on browser (tap to return to phone)',
      audio_on_phone: 'Audio on phone (tap to route to browser)',
      telemetry_title: 'Phone battery and temperature'
    },
    es: {
      standby: 'EN ESPERA',
      live: 'LIVE',
      btn_install: '⬇ Instalar',
      btn_favorites: '★ Favoritas',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Ajustes',
      btn_retry: 'Reintentar',
      btn_unpair: 'Cambiar teléfono',
      btn_pair: 'Vincular',
      pair_title: 'Vincular CarBeam',
      pair_desc: 'En tu teléfono abre <strong>CarBeam → Ajustes → Vincular navegador</strong> e introduce el código temporal:',
      pair_hint: 'Conexión P2P directa por el Hotspot Wi-Fi de tu teléfono.',
      pair_invalid: 'Código inválido o caducado',
      pair_net_err: 'No se pudo conectar con el servidor de vinculación',
      splash_connecting: 'Conectando por P2P local...',
      splash_hint: 'Asegúrate de estar en el Hotspot Wi-Fi de tu teléfono con CarBeam proyectando.',
      status_waiting_phone: 'Esperando respuesta del teléfono...',
      status_adjusting: 'Ajustando pantalla...',
      status_waiting_video: 'Conectado P2P. Esperando imagen del teléfono...',
      status_interrupted: 'Conexión interrumpida. Reconectando...',
      status_lan_fallback: 'LAN directa no disponible. Probando relay...',
      status_disconnected_other: 'Sesión desconectada (puede estar activa en otro dispositivo). Pulsa Reintentar para conectar aquí.',
      audio_on_browser: 'Audio en navegador (toca para pasar al teléfono)',
      audio_on_phone: 'Audio en teléfono (toca para traer al navegador)',
      telemetry_title: 'Batería y temperatura del teléfono'
    },
    fr: {
      standby: 'EN ATTENTE',
      live: 'LIVE',
      btn_install: '⬇ Installer',
      btn_favorites: '★ Favoris',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Paramètres',
      btn_retry: 'Réessayer',
      btn_unpair: 'Changer de téléphone',
      btn_pair: 'Associer',
      pair_title: 'Associer CarBeam',
      pair_desc: 'Sur votre téléphone ouvrez <strong>CarBeam → Paramètres → Associer le navigateur</strong> et saisissez le code temporaire :',
      pair_hint: 'Connexion P2P directe via le point d’accès Wi-Fi de votre téléphone.',
      pair_invalid: 'Code invalide ou expiré',
      pair_net_err: 'Impossible de joindre le serveur d’association',
      splash_connecting: 'Connexion P2P locale...',
      splash_hint: 'Vérifiez que vous êtes connecté au point d’accès Wi-Fi de votre téléphone avec CarBeam actif.',
      status_waiting_phone: 'En attente de la réponse du téléphone...',
      status_adjusting: 'Ajustement de l’écran...',
      status_waiting_video: 'P2P connecté. En attente de l’image...',
      status_interrupted: 'Connexion interrompue. Reconnexion...',
      status_lan_fallback: 'LAN direct indisponible. Essai du relais...',
      status_disconnected_other: 'Session déconnectée (peut être active sur un autre appareil). Touchez Réessayer.',
      audio_on_browser: 'Audio sur navigateur (toucher pour revenir au téléphone)',
      audio_on_phone: 'Audio sur téléphone (toucher pour envoyer au navigateur)',
      telemetry_title: 'Batterie et température du téléphone'
    },
    de: {
      standby: 'BEREIT',
      live: 'LIVE',
      btn_install: '⬇ Installieren',
      btn_favorites: '★ Favoriten',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Einstellungen',
      btn_retry: 'Erneut versuchen',
      btn_unpair: 'Telefon wechseln',
      btn_pair: 'Koppeln',
      pair_title: 'CarBeam koppeln',
      pair_desc: 'Öffne auf deinem Telefon <strong>CarBeam → Einstellungen → Browser koppeln</strong> und gib den temporären Code ein:',
      pair_hint: 'Direkte lokale P2P-Verbindung über den WLAN-Hotspot deines Telefons.',
      pair_invalid: 'Ungültiger oder abgelaufener Code',
      pair_net_err: 'Kopplungsserver nicht erreichbar',
      splash_connecting: 'Lokale P2P-Verbindung wird hergestellt...',
      splash_hint: 'Stelle sicher, dass du mit dem WLAN-Hotspot deines Telefons verbunden bist und CarBeam projiziert.',
      status_waiting_phone: 'Warte auf Antwort vom Telefon...',
      status_adjusting: 'Bildschirm wird angepasst...',
      status_waiting_video: 'P2P verbunden. Warte auf Bild...',
      status_interrupted: 'Verbindung unterbrochen. Verbinde neu...',
      status_lan_fallback: 'Direktes LAN nicht verfügbar. Versuche Relay...',
      status_disconnected_other: 'Sitzung getrennt (eventuell auf anderem Gerät aktiv). Tippe auf Erneut versuchen.',
      audio_on_browser: 'Audio im Browser (tippen für Telefon)',
      audio_on_phone: 'Audio auf Telefon (tippen für Browser)',
      telemetry_title: 'Akku und Temperatur des Telefons'
    },
    it: {
      standby: 'IN ATTESA',
      live: 'LIVE',
      btn_install: '⬇ Installa',
      btn_favorites: '★ Preferite',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Impostazioni',
      btn_retry: 'Riprova',
      btn_unpair: 'Cambia telefono',
      btn_pair: 'Associa',
      pair_title: 'Associa CarBeam',
      pair_desc: 'Sul telefono apri <strong>CarBeam → Impostazioni → Associa browser</strong> e inserisci il codice temporaneo:',
      pair_hint: 'Connessione P2P diretta tramite l’Hotspot Wi-Fi del telefono.',
      pair_invalid: 'Codice non valido o scaduto',
      pair_net_err: 'Impossibile contattare il server di associazione',
      splash_connecting: 'Connessione P2P locale...',
      splash_hint: 'Assicurati di essere connesso all’Hotspot Wi-Fi del telefono con CarBeam in proiezione.',
      status_waiting_phone: 'In attesa di risposta dal telefono...',
      status_adjusting: 'Adattamento schermo...',
      status_waiting_video: 'P2P connesso. In attesa del video...',
      status_interrupted: 'Connessione interrotta. Riconnessione...',
      status_lan_fallback: 'LAN diretta non disponibile. Provo relay...',
      status_disconnected_other: 'Sessione disconnessa (potrebbe essere attiva su un altro dispositivo). Tocca Riprova.',
      audio_on_browser: 'Audio nel browser (tocca per tornare al telefono)',
      audio_on_phone: 'Audio sul telefono (tocca per portare nel browser)',
      telemetry_title: 'Batteria e temperatura del telefono'
    },
    pt: {
      standby: 'EM ESPERA',
      live: 'LIVE',
      btn_install: '⬇ Instalar',
      btn_favorites: '★ Favoritas',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Definições',
      btn_retry: 'Tentar novamente',
      btn_unpair: 'Mudar telefone',
      btn_pair: 'Emparelhar',
      pair_title: 'Emparelhar CarBeam',
      pair_desc: 'No telefone abra <strong>CarBeam → Definições → Emparelhar navegador</strong> e introduza o código temporário:',
      pair_hint: 'Ligação P2P direta pelo Hotspot Wi-Fi do telefone.',
      pair_invalid: 'Código inválido ou expirado',
      pair_net_err: 'Não foi possível contactar o servidor de emparelhamento',
      splash_connecting: 'A ligar por P2P local...',
      splash_hint: 'Certifique-se de que está no Hotspot Wi-Fi do telefone com o CarBeam a projetar.',
      status_waiting_phone: 'A aguardar resposta do telefone...',
      status_adjusting: 'A ajustar ecrã...',
      status_waiting_video: 'P2P ligado. A aguardar imagem...',
      status_interrupted: 'Ligação interrompida. A religar...',
      status_lan_fallback: 'LAN direta indisponível. A tentar relay...',
      status_disconnected_other: 'Sessão desligada (pode estar ativa noutro dispositivo). Toque em Tentar novamente.',
      audio_on_browser: 'Áudio no navegador (toque para voltar ao telefone)',
      audio_on_phone: 'Áudio no telefone (toque para enviar ao navegador)',
      telemetry_title: 'Bateria e temperatura do telefone'
    },
    nl: {
      standby: 'STAND-BY',
      live: 'LIVE',
      btn_install: '⬇ Installeren',
      btn_favorites: '★ Favorieten',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Instellingen',
      btn_retry: 'Opnieuw',
      btn_unpair: 'Andere telefoon',
      btn_pair: 'Koppelen',
      pair_title: 'CarBeam koppelen',
      pair_desc: 'Open op je telefoon <strong>CarBeam → Instellingen → Browser koppelen</strong> en voer de tijdelijke code in:',
      pair_hint: 'Directe lokale P2P-verbinding via de Wi-Fi-hotspot van je telefoon.',
      pair_invalid: 'Ongeldige of verlopen code',
      pair_net_err: 'Kan koppelserver niet bereiken',
      splash_connecting: 'Verbinden via lokaal P2P...',
      splash_hint: 'Zorg dat je verbonden bent met de Wi-Fi-hotspot van je telefoon terwijl CarBeam projecteert.',
      status_waiting_phone: 'Wachten op reactie van telefoon...',
      status_adjusting: 'Scherm aanpassen...',
      status_waiting_video: 'P2P verbonden. Wachten op beeld...',
      status_interrupted: 'Verbinding verbroken. Opnieuw verbinden...',
      status_lan_fallback: 'Direct LAN niet beschikbaar. Relay proberen...',
      status_disconnected_other: 'Sessie verbroken (mogelijk actief op een ander apparaat). Tik op Opnieuw.',
      audio_on_browser: 'Audio in browser (tik voor telefoon)',
      audio_on_phone: 'Audio op telefoon (tik voor browser)',
      telemetry_title: 'Batterij en temperatuur van telefoon'
    },
    no: {
      standby: 'KLAR',
      live: 'LIVE',
      btn_install: '⬇ Installer',
      btn_favorites: '★ Favoritter',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ Innstillinger',
      btn_retry: 'Prøv igjen',
      btn_unpair: 'Bytt telefon',
      btn_pair: 'Koble til',
      pair_title: 'Koble til CarBeam',
      pair_desc: 'Åpne <strong>CarBeam → Innstillinger → Koble til nettleser</strong> på telefonen og skriv inn engangskoden:',
      pair_hint: 'Direkte lokal P2P-tilkobling via telefonens Wi-Fi-sone.',
      pair_invalid: 'Ugyldig eller utløpt kode',
      pair_net_err: 'Kunne ikke nå tilkoblingsserveren',
      splash_connecting: 'Kobler til via lokal P2P...',
      splash_hint: 'Sørg for at du er koblet til telefonens Wi-Fi-sone mens CarBeam projiserer.',
      status_waiting_phone: 'Venter på svar fra telefonen...',
      status_adjusting: 'Tilpasser skjermen...',
      status_waiting_video: 'P2P tilkoblet. Venter på bilde...',
      status_interrupted: 'Tilkobling avbrutt. Kobler til på nytt...',
      status_lan_fallback: 'Direkte LAN utilgjengelig. Prøver relay...',
      status_disconnected_other: 'Økten ble frakoblet (kan være aktiv på en annen enhet). Trykk Prøv igjen.',
      audio_on_browser: 'Lyd i nettleser (trykk for telefon)',
      audio_on_phone: 'Lyd på telefon (trykk for nettleser)',
      telemetry_title: 'Telefonens batteri og temperatur'
    },
    zh: {
      standby: '待机中',
      live: 'LIVE',
      btn_install: '⬇ 安装',
      btn_favorites: '★ 收藏',
      btn_apps: '⊞ Apps',
      btn_settings: '⚙ 设置',
      btn_retry: '重试',
      btn_unpair: '更换手机',
      btn_pair: '配对',
      pair_title: '配对 CarBeam',
      pair_desc: '在手机上打开 <strong>CarBeam → 设置 → 配对浏览器</strong> 并输入临时配对码：',
      pair_hint: '通过手机 Wi-Fi 热点进行本地 P2P 直连。',
      pair_invalid: '配对码无效或已过期',
      pair_net_err: '无法连接到配对服务器',
      splash_connecting: '正在通过本地 P2P 连接...',
      splash_hint: '请确保已连接手机 Wi-Fi 热点且 CarBeam 正在投屏。',
      status_waiting_phone: '等待手机响应...',
      status_adjusting: '正在自适应屏幕...',
      status_waiting_video: 'P2P 已连接，等待画面...',
      status_interrupted: '连接中断，正在重连...',
      status_lan_fallback: '局域网直连不可用，尝试中继...',
      status_disconnected_other: '会话已断开（可能已在其他设备连接）。点击重试以在此连接。',
      audio_on_browser: '音频在浏览器播放（点击切回手机）',
      audio_on_phone: '音频在手机播放（点击切到浏览器）',
      telemetry_title: '手机电量与温度'
    }
  };

  const STORAGE_KEY = 'carbeam_lang_override';

  function normalizeCode(code) {
    const base = String(code || '').toLowerCase().split('-')[0];
    if (base === 'nb' || base === 'nn') return 'no';
    return DICTS[base] ? base : '';
  }

  function detectLang() {
    try {
      const saved = typeof localStorage !== 'undefined' ? localStorage.getItem(STORAGE_KEY) : '';
      const normSaved = normalizeCode(saved);
      if (normSaved) return normSaved;
    } catch (_) {}
    const raw = (typeof navigator !== 'undefined' && (navigator.language || (navigator.languages && navigator.languages[0]))) || 'en';
    return normalizeCode(raw) || 'en';
  }

  let lang = detectLang();
  let dict = DICTS[lang] || DICTS.en;

  const api = {
    get lang() { return lang; },
    DICTS,
    t(key) {
      return (dict && dict[key]) || DICTS.en[key] || key;
    },
    setLang(code) {
      const norm = normalizeCode(code);
      try {
        if (typeof localStorage !== 'undefined') {
          if (norm) localStorage.setItem(STORAGE_KEY, norm);
          else localStorage.removeItem(STORAGE_KEY);
        }
      } catch (_) {}
      lang = norm || detectLang();
      dict = DICTS[lang] || DICTS.en;
      api.applyDom();
      return lang;
    },
    applyDom() {
      if (typeof document === 'undefined') return;
      document.documentElement.lang = lang;
      document.querySelectorAll('[data-i18n]').forEach((el) => {
        el.textContent = api.t(el.getAttribute('data-i18n'));
      });
      document.querySelectorAll('[data-i18n-html]').forEach((el) => {
        el.innerHTML = api.t(el.getAttribute('data-i18n-html'));
      });
      document.querySelectorAll('[data-i18n-title]').forEach((el) => {
        el.title = api.t(el.getAttribute('data-i18n-title'));
      });
    }
  };

  if (typeof window !== 'undefined') {
    window.CarBeamI18n = api;
  }
  if (typeof globalThis !== 'undefined') {
    globalThis.CarBeamI18n = api;
  }
})();
