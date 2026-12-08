/*
 * Draws the charts of the report pages (Module 7) with the local copy of Chart.js.
 *
 * The numbers are not in this file and not in a script on the page: each chart
 * reads them from the table under it (data-label and data-<series> on every row),
 * so the page is complete without JavaScript and the chart can never show
 * anything the table does not. Labels are read with getAttribute and handed to
 * Chart.js, which draws them on the canvas as text. Nothing here writes markup
 * into the page, builds code from text or talks to a server.
 */
(function () {
  'use strict';

  // 1. Without Chart.js the tables stay as they are and the canvases stay hidden.
  if (typeof Chart === 'undefined') {
    return;
  }

  var TYPES = ['bar', 'hbar', 'doughnut', 'line'];
  var PALETTE = ['primary', 'success', 'warning', 'danger', 'info', 'secondary', 'dark'];
  var SERIES_KEY = /^[a-z]+$/;
  var FALLBACK_COLOUR = '#6c757d';

  var rootStyle = getComputedStyle(document.documentElement);
  var reducedMotion = typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  // 5. A Bootstrap colour by its name, as the local stylesheet defines it.
  function colourOf(name) {
    var value = rootStyle.getPropertyValue('--bs-' + name).trim();
    return value === '' ? FALLBACK_COLOUR : value;
  }

  function paletteColour(index) {
    return colourOf(PALETTE[index % PALETTE.length]);
  }

  // A row's own colour only when it is one of the known names; otherwise the palette in order.
  function rowColour(row, index) {
    var name = row.getAttribute('data-colour');
    return PALETTE.indexOf(name) >= 0 ? colourOf(name) : paletteColour(index);
  }

  // 3. The series are the table headers that name one: data-series="created".
  function seriesOf(table) {
    var series = [];
    var headers = table.querySelectorAll('thead th[data-series]');
    for (var i = 0; i < headers.length; i++) {
      var key = headers[i].getAttribute('data-series');
      if (SERIES_KEY.test(key)) {
        series.push({ key: key, name: headers[i].textContent });
      }
    }
    return series;
  }

  // 4. One number per row and series; anything that is not a finite number counts as 0.
  function numberOf(row, key) {
    var value = Number(row.getAttribute('data-' + key));
    return isFinite(value) ? value : 0;
  }

  function build(canvas) {
    // 2. A known chart type, and a table to read.
    var type = canvas.getAttribute('data-chart');
    if (TYPES.indexOf(type) < 0) {
      return;
    }
    var table = document.getElementById(canvas.getAttribute('data-source'));
    if (!table || table.tagName !== 'TABLE') {
      return;
    }
    var series = seriesOf(table);
    var rows = table.querySelectorAll('tbody tr[data-label]');
    if (series.length === 0 || rows.length === 0) {
      return;
    }

    var labels = [];
    var rowColours = [];
    var r;
    for (r = 0; r < rows.length; r++) {
      labels.push(rows[r].getAttribute('data-label'));
      rowColours.push(rowColour(rows[r], r));
    }

    var isLine = type === 'line';
    var datasets = [];
    for (var s = 0; s < series.length; s++) {
      var values = [];
      for (r = 0; r < rows.length; r++) {
        values.push(numberOf(rows[r], series[s].key));
      }
      // A line takes one colour per series; bars and slices take one per row.
      var colour = isLine ? paletteColour(s) : rowColours;
      datasets.push({
        label: series[s].name,
        data: values,
        backgroundColor: colour,
        borderColor: colour,
        borderWidth: isLine ? 2 : 1
      });
    }

    // 6. Options.
    var options = {
      responsive: true,
      plugins: { legend: { display: type === 'doughnut' || isLine } }
    };
    if (reducedMotion) {
      options.animation = false;
    }
    if (type !== 'doughnut') {
      // Counts of tickets: start at zero, whole numbers only.
      var countAxis = { beginAtZero: true, ticks: { precision: 0 } };
      if (type === 'hbar') {
        options.indexAxis = 'y';
        options.scales = { x: countAxis };
      } else {
        options.scales = { y: countAxis };
      }
    }

    var chart = new Chart(canvas, {
      type: type === 'hbar' ? 'bar' : type,
      data: { labels: labels, datasets: datasets },
      options: options
    });

    // 7. Only a chart that was built is shown.
    var box = canvas.closest('.fixdesk-chart');
    if (box) {
      box.classList.remove('d-none');
      chart.resize();
    }
  }

  var canvases = document.querySelectorAll('canvas[data-chart]');
  for (var c = 0; c < canvases.length; c++) {
    try {
      build(canvases[c]);
    } catch (error) {
      // This chart stays hidden; its table is still on the page, and the other charts are still drawn.
    }
  }
})();
