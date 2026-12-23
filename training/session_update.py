"""Локальное дообучение линейного слоя по заранее рассчитанным признакам.

Вход: NPZ с features [N,D], labels [N] (индексы классов), groups [N]
(физическая машина), replay [M,D]. Все варианты одного автомобиля имеют одну
группу, а снимки, отложенные для проверки, не должны присутствовать во входе.
"""
import argparse
import numpy as np
from collections import Counter
from pathlib import Path


def update(base, replay, features, labels, groups, strength=4.0, ridge=.15):
    base, replay, features = (np.asarray(x, dtype=np.float64) for x in (base, replay, features))
    labels, groups = np.asarray(labels, dtype=int), np.asarray(groups, dtype=str)
    if base.ndim != 2 or replay.ndim != 2 or features.ndim != 2:
        raise ValueError('Ожидались двумерные массивы')
    n, width = features.shape
    if n == 0 or replay.shape[1] != width or base.shape[0] != width:
        raise ValueError('Несовместимые признаки')
    if len(labels) != n or len(groups) != n or min(labels) < 0 or max(labels) >= base.shape[1]:
        raise ValueError('Неверные метки')
    if not all(np.isfinite(x).all() for x in (base, replay, features)) or strength <= 0 or ridge <= 0:
        raise ValueError('Неверные коэффициенты')
    by_group = {}
    for group, label in zip(groups, labels):
        if group in by_group and by_group[group] != label:
            raise ValueError('У одного автомобиля несколько разных моделей')
        by_group[group] = label
    counts = Counter(groups)
    scale = np.array([1 / np.sqrt(counts[g]) for g in groups])
    samples = features * scale[:, None]
    anchor = replay.T @ replay + ridge * np.eye(width)
    projection = np.linalg.solve(anchor, samples.T)
    targets = np.eye(base.shape[1])[labels]
    changed = np.unique(labels)
    residual = (targets[:, changed] - features @ base[:, changed]) * scale[:, None]
    correction = projection @ np.linalg.solve(np.eye(n) / strength + samples @ projection, residual)
    result = base.copy()
    result[:, changed] += correction
    return result.astype(np.float32)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', required=True, help='NPZ с массивом weights [D,C]')
    parser.add_argument('--data', required=True, help='NPZ с features, labels, groups, replay')
    parser.add_argument('--out', required=True, help='Путь для новой матрицы NPZ')
    args = parser.parse_args()
    with np.load(args.base, allow_pickle=False) as b, np.load(args.data, allow_pickle=False) as d:
        result = update(b['weights'], d['replay'], d['features'], d['labels'], d['groups'])
        np.savez(Path(args.out), weights=result)


if __name__ == '__main__':
    main()
