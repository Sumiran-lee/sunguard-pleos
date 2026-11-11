# 보정된 턴테이블 카메라. 차량 중심 좌표: Xc 앞(+), Y 왼쪽(+), z 위. n = 2.5175 - Xc.
import numpy as np
D = 20.5; S0 = 156.7; F = S0 * D; E = 0.0286; HT = 0.7293
def phi(k): return np.radians((k - 56) * 6.0)
def project(n, y, z, k):
    X = 2.5175 - np.asarray(n, float); p = phi(k); Z = np.asarray(z, float) - HT
    a = X * np.cos(p) + y * np.sin(p); b = -X * np.sin(p) + y * np.cos(p)
    depth = D - (a * np.cos(E) + Z * np.sin(E)); v = Z * np.cos(E) - a * np.sin(E)
    return 470 + F * b / depth, 257.5 - F * v / depth
def side(col, row, y, k=11):
    """옆모습(프레임 11: 왼쪽, 41: 오른쪽) 픽셀이 반폭 y 인 면 위에 있을 때의 (n, z)."""
    sgn = 1 if k == 11 else -1
    s = F / (D - abs(y)); n = 2.5175 + sgn * (col - 470) / s
    z = HT + (257.5 - row) / s + abs(y) * E
    return n, z
