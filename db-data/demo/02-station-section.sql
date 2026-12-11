-- Участки (02-section.tsv): станции по крупным городам входят в участок; станция без участка - сама по себе.
update station set section = 1 where id in (129, 561); -- Акмолинский
update station set section = 2 where id in (102, 103); -- Алматинский
update station set section = 3 where id in (382, 383); -- Карагандинский
update station set section = 4 where id in (844); -- Шымкентский
update station set section = 5 where id = 838; -- Шу
update station set section = 6 where id = 652; -- Сары-Шаган
