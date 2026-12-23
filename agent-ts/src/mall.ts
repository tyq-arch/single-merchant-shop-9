import { config } from "./config";

export type Product = {
  id: string;
  name: string;
  price: number;
  stock: number;
  category: string;
  description: string;
  is_custom?: boolean;
  attributes: Record<string, unknown>;
  images: string[];
};

export type Knowledge = {
  id: string;
  category: string;
  title: string;
  content: string;
};

async function internalGet<T>(path: string): Promise<T> {
  const response = await fetch(config.javaBaseUrl + path, {
    headers: { "X-Internal-Token": config.internalToken },
    signal: AbortSignal.timeout(5000),
  });
  if (!response.ok) {
    throw new Error(`Java 内部接口 ${path} 返回 ${response.status}`);
  }
  return (await response.json()) as T;
}

/** 商品不存在或未上架时返回 null，由 prompt 提示「未指定商品」。 */
export async function getProduct(productId: string): Promise<Product | null> {
  try {
    return await internalGet<Product>(`/internal/v1/products/${encodeURIComponent(productId)}`);
  } catch (error) {
    console.warn("[mall] 读取商品失败：", productId, (error as Error).message);
    return null;
  }
}

/** 按问题取商家政策；知识库小时 Java 会返回全部或 top-k。 */
export async function searchKnowledge(question: string, limit = 8): Promise<Knowledge[]> {
  const query = encodeURIComponent(question);
  const result = await internalGet<{ items: Knowledge[] }>(
    `/internal/v1/knowledge?q=${query}&limit=${limit}`,
  );
  return result.items ?? [];
}
