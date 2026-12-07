/*
 * New-ticket form: shows the campus security number as soon as the reporter
 * answers "Yes" to "Is anyone in danger right now?". Without JavaScript the
 * number is always visible (the page has a <noscript> copy).
 */
(function () {
  'use strict';

  var help = document.getElementById('danger-help');
  var answers = document.querySelectorAll('input[name="formInDanger"]');
  if (!help || answers.length === 0) {
    return;
  }

  function refresh() {
    var yes = document.querySelector('input[name="formInDanger"][value="true"]');
    help.classList.toggle('d-none', !(yes && yes.checked));
  }

  for (var i = 0; i < answers.length; i++) {
    answers[i].addEventListener('change', refresh);
  }
  refresh();
})();
