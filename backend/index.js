require('dotenv').config();
const express = require('express');
const app = express();

const PORT = process.env.PORT || 3000;
const API = 'https://api.clashroyale.com/v1';

app.get('/', (req, res) => {
  res.json({
    status: 'online',
    service: 'Royale Scout API'
  });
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
