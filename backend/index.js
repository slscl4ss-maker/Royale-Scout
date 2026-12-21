require('dotenv').config();
const express = require('express');
const app = express();

const PORT = process.env.PORT || 3000;
const API = 'https://proxy.royaleapi.dev/v1';

app.get('/', (req, res) => {
  res.json({
    status: 'online',
    service: 'Royale Scout API'
  });
});


const players = new Map();

function indexPlayer(player) {
    if (!player || !player.tag || !player.name) return;

    players.set(player.tag, {
        tag: player.tag,
        name: player.name,
        trophies: player.trophies ?? 0,
        clan: player.clan?.name ?? null
    });

    if (players.size > 50000) {
        players.delete(players.keys().next().value);
    }
}


function normalizeName(name) {
  return String(name || '')
    .normalize('NFKD')
    .replace(/\p{M}/gu, '')
    .toLowerCase()
    .replace(/[\uA7A8\uA7A9]/g, 's')
    .replace(/ł/g, 'l')
    .replace(/ø/g, 'o')
    .replace(/đ/g, 'd')
    .replace(/æ/g, 'ae')
    .replace(/œ/g, 'oe')
    .replace(/ß/g, 'ss');
}

app.get('/search', (req, res) => {
    const q = String(req.query.name || '')
        .trim().toLowerCase();

    if (q.length < 2 || q.length > 100) {
        return res.status(400).json({
            error: 'Enter a valid player name'
        });
    }

    const results = [...players.values()]
        .filter(p => normalizeName(p.name).includes(normalizeName(q)))
        .sort((a, b) => b.trophies - a.trophies)
        .slice(0, 30);

    res.json({
        totalIndexed: players.size,
        results
    });
});

app.get('/index/status', (req, res) => {
    res.json({ players: players.size });
});

async function getPlayer(req, res, suffix = '') {
  const tag = req.params.tag
    .replace(/^#/, '').toUpperCase();

  if (!/^[0289PYLQGRJCUV]+$/.test(tag)) {
    return res.status(400).json({
      error: 'Invalid player tag'
    });
  }

  if (!process.env.CLASH_API_TOKEN) {
    return res.status(503).json({
      error: 'API token not configured'
    });
  }

  try {
    const response = await fetch(
      `${API}/players/${encodeURIComponent('#' + tag)}${suffix}`,
      {
        headers: {
          Authorization: `Bearer ${process.env.CLASH_API_TOKEN}`
        },
        signal: AbortSignal.timeout(10000)
      }
    );

    const data = await response.json();

        if (response.ok) {
            if (Array.isArray(data)) {
                for (const battle of data) {
                    for (const player of battle.team || []) {
                        indexPlayer(player);
                    }
                    for (const player of battle.opponent || []) {
                        indexPlayer(player);
                    }
                }
            } else {
                indexPlayer(data);
            }
        }

    res.status(response.status).json(data);
  } catch (error) {
    res.status(502).json({
      error: 'Clash Royale API unavailable'
    });
  }
}

app.get('/player/:tag', (req, res) => {
  getPlayer(req, res);
});

app.get('/battlelog/:tag', (req, res) => {
  getPlayer(req, res, '/battlelog');
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`Royale Scout API running on port ${PORT}`);
});
